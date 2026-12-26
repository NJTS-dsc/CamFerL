package org.camferl;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Video H.264 para el monitor WiFi, en vez de fotos JPEG.
 *
 * Coge los cuadros que ya saca el preview (limpios, sin el overlay) y los
 * pasa por el codificador H.264 del movil. La salida se empaqueta como MP4
 * troceado (fMP4) para que el navegador la reproduzca con Media Source
 * Extensions: un trozo inicial (ftyp+moov con la configuracion del AVC) y
 * luego un fragmento (moof+mdat) por cuadro. Asi el navegador ve video de
 * verdad a 15-20 fps y gasta menos red que con las fotos.
 */
public class MonitorVideo {

    private static final String TAG = "CamFerL-monitor";
    private static final String MIME = "video/avc";
    private static final int TIMESCALE = 90000;   // reloj del video (90000 = 1 s)
    private static final int MAX_CLIENTS = 4;

    /** Un espectador: recibe trozos ya listos por el servidor HTTP. */
    public interface Client {
        void send(byte[] data) throws IOException;
        void close();
    }

    private static final class Sub {
        Client c;
        boolean awaitKey;   // un espectador nuevo empieza en el primer cuadro clave
        Sub(Client c, boolean awaitKey) { this.c = c; this.awaitKey = awaitKey; }
    }

    private MediaCodec codec;
    private int width, height, fps, bitrate;
    private int colorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;
    private boolean running = false;
    private int frameIndex = 0;
    private long dts = 0;          // tiempo del siguiente cuadro (en TIMESCALE)
    private long seq = 0;          // numero de fragmento MP4

    private byte[] sps, pps;
    private byte[] init;           // ftyp+moov
    private String codecStr;
    private byte[] yuv = new byte[0];

    private final List<Sub> clients = new ArrayList<>();
    private final Object lock = new Object();
    private volatile int waiters = 0;

    public synchronized boolean isRunning() { return running; }
    public synchronized int width() { return width; }
    public synchronized int height() { return height; }
    public synchronized String codecString() { return codecStr; }

    public int clients() { synchronized (lock) { return clients.size(); } }

    /** Hay un navegador esperando el primer cuadro (antes de estar dado de alta). */
    public void addWaiter() { waiters++; }
    public void removeWaiter() { waiters--; }

    /** Se sacan cuadros si hay espectadores o alguien a punto de serlo. */
    public boolean wantsFrames() { return waiters > 0 || clients() > 0; }

    /**
     * Arranca (o reinicia, si cambia el tamano) el codificador.
     * Al reiniciar se cierra a los espectadores para que vuelvan a conectar
     * y reciban el trozo inicial nuevo.
     */
    public synchronized boolean start(int w, int h, int fps, int bitrate) {
        if (running && w == width && h == height) return true;
        stopInternal();
        width = w;
        height = h;
        this.fps = Math.max(1, fps);
        this.bitrate = bitrate;
        try {
            MediaCodecInfo info = pickEncoder();
            int cf = pickColorFormat(info);
            codec = MediaCodec.createByCodecName(info.getName());
            MediaFormat fmt = MediaFormat.createVideoFormat(MIME, w, h);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, cf);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, this.fps);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);   // cuadro clave cada segundo
            try {
                fmt.setInteger(MediaFormat.KEY_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            } catch (Exception ignored) { }
            try {
                fmt.setInteger(MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
            } catch (Exception ignored) { }
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            colorFormat = cf;
            frameIndex = 0;
            dts = 0;
            seq = 0;
            sps = null;
            pps = null;
            init = null;
            codecStr = null;
            yuv = new byte[0];
            running = true;
            return true;
        } catch (Exception e) {
            Log.w(TAG, "video del monitor: no arranca", e);
            stopInternal();
            return false;
        }
    }

    public synchronized void stop() {
        stopInternal();
    }

    private void stopInternal() {
        running = false;
        List<Sub> cs;
        synchronized (lock) {
            cs = new ArrayList<>(clients);
            clients.clear();
        }
        for (Sub s : cs) {
            try { s.c.close(); } catch (Exception ignored) { }
        }
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) { }
            try { codec.release(); } catch (Exception ignored) { }
            codec = null;
        }
        synchronized (this) { notifyAll(); }
    }

    /** Espera a tener el trozo inicial (ftyp+moov) listo. */
    public byte[] waitInit(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (this) {
            while (init == null && running) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                try { wait(left); } catch (InterruptedException e) { break; }
            }
            return init;
        }
    }

    /** Da de alta a un espectador: le manda el trozo inicial y espera al cuadro clave. */
    public boolean addClient(Client c) {
        synchronized (lock) {
            if (!running || init == null || clients.size() >= MAX_CLIENTS) return false;
            try {
                c.send(init);
            } catch (IOException e) {
                try { c.close(); } catch (Exception ignored) { }
                return false;
            }
            clients.add(new Sub(c, true));
            return true;
        }
    }

    public void removeClient(Client c) {
        synchronized (lock) {
            for (int i = clients.size() - 1; i >= 0; i--) {
                if (clients.get(i).c == c) clients.remove(i);
            }
        }
    }

    /** Codifica un cuadro del preview (llamado siempre desde el mismo hilo). */
    public synchronized void encode(Bitmap bm) {
        if (!running || codec == null) return;
        try {
            int w = bm.getWidth();
            int h = bm.getHeight();
            if (w != width || h != height) return;
            int[] px = new int[w * h];
            bm.getPixels(px, 0, w, 0, 0, w, h);
            toYuv(px, w, h);
            int idx = codec.dequeueInputBuffer(20000);
            if (idx < 0) return;   // codificador lleno: se salta este cuadro
            ByteBuffer ib = codec.getInputBuffer(idx);
            if (ib == null) return;
            ib.clear();
            ib.put(yuv, 0, yuv.length);
            long pts = frameIndex * 1_000_000L / Math.max(1, fps);
            codec.queueInputBuffer(idx, 0, yuv.length, pts, 0);
            frameIndex++;
            drain();
        } catch (Exception e) {
            Log.w(TAG, "video del monitor: encode", e);
        }
    }

    // ------------------------------------------------------------------ codificador

    private static MediaCodecInfo pickEncoder() throws IOException {
        MediaCodecInfo any = null;
        for (MediaCodecInfo ci : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!ci.isEncoder()) continue;
            boolean ok = false;
            for (String t : ci.getSupportedTypes()) {
                if (t.equalsIgnoreCase(MIME)) { ok = true; break; }
            }
            if (!ok) continue;
            if (any == null) any = ci;
            boolean hw = true;
            try { hw = ci.isHardwareAccelerated(); } catch (Throwable ignored) { }
            if (hw) return ci;
        }
        if (any == null) throw new IOException("sin codificador H.264");
        return any;
    }

    private static int pickColorFormat(MediaCodecInfo info) {
        try {
            MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(MIME);
            boolean planar = false, flex = false;
            for (int cf : caps.colorFormats) {
                if (cf == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) return cf;
                if (cf == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) planar = true;
                if (cf == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) flex = true;
            }
            if (planar) return MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;
            if (flex) return MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible;
        } catch (Exception ignored) { }
        return MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;
    }

    private void drain() {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        while (true) {
            int idx = codec.dequeueOutputBuffer(bi, 0);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    MediaFormat f = codec.getOutputFormat();
                    ByteBuffer c0 = f.getByteBuffer("csd-0");
                    ByteBuffer c1 = f.getByteBuffer("csd-1");
                    if (c0 != null) extractConfig(toBytes(c0));
                    if (c1 != null) extractConfig(toBytes(c1));
                } catch (Exception ignored) { }
                continue;
            }
            if (idx < 0) continue;
            try {
                ByteBuffer ob = codec.getOutputBuffer(idx);
                if (ob != null && bi.size > 0) {
                    ob.position(bi.offset);
                    ob.limit(bi.offset + bi.size);
                    byte[] d = new byte[bi.size];
                    ob.get(d);
                    handleOutput(d, (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0);
                }
            } catch (Exception ignored) {
            } finally {
                codec.releaseOutputBuffer(idx, false);
            }
        }
    }

    private static byte[] toBytes(ByteBuffer b) {
        ByteBuffer d = b.duplicate();
        d.position(0);
        byte[] r = new byte[d.remaining()];
        d.get(r);
        return r;
    }

    /** Saca SPS/PPS de un trozo Annex-B (csd-0/csd-1). */
    private void extractConfig(byte[] d) {
        for (byte[] nal : splitNals(d)) {
            int t = nal[0] & 0x1F;
            if (t == 7) sps = nal;
            else if (t == 8) pps = nal;
        }
    }

    private void handleOutput(byte[] d, boolean config) {
        List<byte[]> nals = splitNals(d);
        List<byte[]> video = new ArrayList<>();
        boolean key = false;
        boolean vcl = false;   // imagen de verdad (no solo SEI o datos extra)
        for (byte[] nal : nals) {
            int t = nal[0] & 0x1F;
            if (t == 7) { sps = nal; continue; }
            if (t == 8) { pps = nal; continue; }
            if (t == 9) continue;               // separador de acceso: fuera
            if (t == 1 || t == 5) vcl = true;
            if (t == 5) key = true;
            video.add(nal);
        }
        if (config || !vcl) {
            maybeBuildInit();
            return;
        }
        maybeBuildInit();
        byte[] in = init;
        if (in == null) return;                 // aun sin SPS/PPS: no se puede reproducir
        int total = 0;
        for (byte[] n : video) total += 4 + n.length;
        byte[] sample = new byte[total];
        int o = 0;
        for (byte[] n : video) {
            be32(sample, o, n.length);
            System.arraycopy(n, 0, sample, o + 4, n.length);
            o += 4 + n.length;
        }
        int dur = Math.max(1, TIMESCALE / Math.max(1, fps));
        byte[] frag = buildFragment(dts, dur, sample, key);
        dts += dur;
        broadcast(frag, key);
    }

    private void maybeBuildInit() {
        if (init != null || sps == null || pps == null) return;
        if (sps.length < 4 || pps.length < 1) return;
        synchronized (this) {
            if (init != null) return;
            init = buildInit(width, height, sps, pps);
            codecStr = String.format("avc1.%02X%02X%02X", sps[1] & 0xFF, sps[2] & 0xFF, sps[3] & 0xFF);
            notifyAll();
        }
    }

    private void broadcast(byte[] frag, boolean key) {
        synchronized (lock) {
            for (int i = clients.size() - 1; i >= 0; i--) {
                Sub s = clients.get(i);
                if (s.awaitKey && !key) continue;
                try {
                    s.c.send(frag);
                    s.awaitKey = false;
                } catch (IOException e) {
                    clients.remove(i);
                    try { s.c.close(); } catch (Exception ignored) { }
                }
            }
        }
    }

    // ------------------------------------------------------------------ ARGB -> YUV420

    /**
     * Convierte el bitmap a YUV420 (NV12 para Exynos, o planar si toca).
     * Se hace por bloques de 2x2 y con enteros: es rapido y sin librerias.
     */
    private void toYuv(int[] px, int w, int h) {
        int need = w * h * 3 / 2;
        if (yuv.length != need) yuv = new byte[need];
        final boolean semi = colorFormat != MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;
        final int uBase = w * h;
        final int plane = w * h / 4;
        final byte[] out = yuv;
        for (int y = 0; y < h; y += 2) {
            int r0 = y * w;
            int r1 = r0 + w;
            int uvRow = (y / 2) * w;
            int cRow = (y / 2) * (w / 2);
            for (int x = 0; x < w; x += 2) {
                int p0 = px[r0 + x], p1 = px[r0 + x + 1];
                int p2 = px[r1 + x], p3 = px[r1 + x + 1];
                int a0 = (p0 >> 16) & 255, b0 = (p0 >> 8) & 255, c0 = p0 & 255;
                int a1 = (p1 >> 16) & 255, b1 = (p1 >> 8) & 255, c1 = p1 & 255;
                int a2 = (p2 >> 16) & 255, b2 = (p2 >> 8) & 255, c2 = p2 & 255;
                int a3 = (p3 >> 16) & 255, b3 = (p3 >> 8) & 255, c3 = p3 & 255;
                out[r0 + x] = (byte) ((77 * a0 + 150 * b0 + 29 * c0) >> 8);
                out[r0 + x + 1] = (byte) ((77 * a1 + 150 * b1 + 29 * c1) >> 8);
                out[r1 + x] = (byte) ((77 * a2 + 150 * b2 + 29 * c2) >> 8);
                out[r1 + x + 1] = (byte) ((77 * a3 + 150 * b3 + 29 * c3) >> 8);
                int sr = a0 + a1 + a2 + a3, sg = b0 + b1 + b2 + b3, sb = c0 + c1 + c2 + c3;
                int u = clamp(((-43 * sr - 85 * sg + 128 * sb) >> 10) + 128);
                int v = clamp(((128 * sr - 107 * sg - 21 * sb) >> 10) + 128);
                if (semi) {
                    int i = uBase + uvRow + x;
                    out[i] = (byte) u;
                    out[i + 1] = (byte) v;
                } else {
                    int ci = cRow + (x >> 1);
                    out[uBase + ci] = (byte) u;
                    out[uBase + plane + ci] = (byte) v;
                }
            }
        }
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    /** Separa un buffer en NALs (acepta Annex-B con start codes o longitud delante). */
    private static List<byte[]> splitNals(byte[] d) {
        List<byte[]> out = new ArrayList<>();
        if (d == null || d.length < 2) return out;
        // Annex-B con start code al principio (lo normal en el codificador)
        boolean annexb = (d[0] == 0 && d[1] == 0 && d[2] == 1)
                || (d.length >= 4 && d[0] == 0 && d[1] == 0 && d[2] == 0 && d[3] == 1);
        // si no, probar formato AVCC: [len 4 bytes][nal]...
        boolean avcc = false;
        if (!annexb && d.length >= 5) {
            long len = ((d[0] & 0xFFL) << 24) | ((d[1] & 0xFFL) << 16) | ((d[2] & 0xFFL) << 8) | (d[3] & 0xFFL);
            if (len > 0 && len + 4 <= d.length) avcc = true;
        }
        if (avcc) {
            int o = 0;
            while (o + 4 <= d.length) {
                int len = ((d[o] & 0xFF) << 24) | ((d[o + 1] & 0xFF) << 16)
                        | ((d[o + 2] & 0xFF) << 8) | (d[o + 3] & 0xFF);
                o += 4;
                if (len <= 0 || o + len > d.length) break;
                byte[] nal = new byte[len];
                System.arraycopy(d, o, nal, 0, len);
                out.add(nal);
                o += len;
            }
            return out;
        }
        // Annex-B: 00 00 01
        int i = 0;
        int start = -1;
        while (i + 2 < d.length) {
            if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1) {
                if (start >= 0) addNal(out, d, start, i);
                i += 3;
                start = i;
            } else {
                i++;
            }
        }
        if (start >= 0) addNal(out, d, start, d.length);
        return out;
    }

    private static void addNal(List<byte[]> out, byte[] d, int from, int to) {
        while (to > from && d[to - 1] == 0) to--;   // ceros de relleno del siguiente start code
        if (to > from) {
            byte[] nal = new byte[to - from];
            System.arraycopy(d, from, nal, 0, nal.length);
            out.add(nal);
        }
    }

    // ------------------------------------------------------------------ MP4 troceado (fMP4)

    private static byte[] ascii(String s) {
        byte[] r = new byte[s.length()];
        for (int i = 0; i < s.length(); i++) r[i] = (byte) s.charAt(i);
        return r;
    }

    private static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    private static byte[] zeros(int n) {
        return new byte[n];
    }

    private static byte[] u16(int v) { return b((v >> 8) & 0xFF, v & 0xFF); }

    private static byte[] u32(int v) {
        return b((v >> 24) & 0xFF, (v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF);
    }

    private static byte[] u64(long v) {
        return b((int) (v >> 56) & 0xFF, (int) (v >> 48) & 0xFF, (int) (v >> 40) & 0xFF,
                (int) (v >> 32) & 0xFF, (int) (v >> 24) & 0xFF, (int) (v >> 16) & 0xFF,
                (int) (v >> 8) & 0xFF, (int) v & 0xFF);
    }

    private static void be32(byte[] a, int o, int v) {
        a[o] = (byte) (v >> 24);
        a[o + 1] = (byte) (v >> 16);
        a[o + 2] = (byte) (v >> 8);
        a[o + 3] = (byte) v;
    }

    private static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int o = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, r, o, p.length);
            o += p.length;
        }
        return r;
    }

    private static byte[] box(String type, byte[]... parts) {
        byte[] body = cat(parts);
        byte[] r = new byte[8 + body.length];
        be32(r, 0, r.length);
        for (int i = 0; i < 4; i++) r[4 + i] = (byte) type.charAt(i);
        System.arraycopy(body, 0, r, 8, body.length);
        return r;
    }

    private static final byte[] MATRIX = {
            0x00, 0x01, 0x00, 0x00, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0x00, 0x01, 0x00, 0x00, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0x40, 0x00, 0x00, 0x00
    };

    /** Trozo inicial: ftyp + moov con la configuracion del AVC (avcC). */
    private static byte[] buildInit(int w, int h, byte[] sps, byte[] pps) {
        byte[] ftyp = box("ftyp", ascii("isom"), b(0, 0, 2, 0),
                ascii("isom"), ascii("iso6"), ascii("avc1"), ascii("mp41"));
        byte[] mvhd = box("mvhd", cat(
                u32(0), u32(0), u32(0),          // version+flags, creation, modification
                u32(1000), u32(0),               // timescale, duration
                u32(0x00010000), b(1, 0, 0, 0),  // rate, volume + reserved
                zeros(8),
                MATRIX,
                zeros(24),
                u32(2)));                        // next track id
        byte[] tkhd = box("tkhd", cat(
                u32(3),                          // version 0, flags: enabled + in movie
                u32(0), u32(0),                  // creation, modification
                u32(1),                          // track id
                u32(0),                          // reserved
                u32(0),                          // duration
                zeros(8),
                zeros(4),                        // layer + alternate group
                zeros(4),                        // volume + reserved
                MATRIX,
                u32(w << 16), u32(h << 16)));
        byte[] mdhd = box("mdhd", cat(
                u32(0), u32(0), u32(0),
                u32(TIMESCALE), u32(0),
                b(0x55, 0xC4),                   // idioma "und"
                zeros(2)));
        byte[] hdlr = box("hdlr", cat(
                u32(0), u32(0), ascii("vide"), zeros(12),
                ascii("VideoHandler"), b(0)));
        byte[] vmhd = box("vmhd", cat(u32(1), zeros(8)));
        byte[] dinf = box("dinf", box("dref", cat(u32(0), u32(1), box("url ", u32(1)))));
        byte[] avcC = box("avcC", cat(
                b(1, sps[1] & 0xFF, sps[2] & 0xFF, sps[3] & 0xFF, 0xFF, 0xE1),
                u16(sps.length), sps,
                b(1), u16(pps.length), pps));
        byte[] avc1 = box("avc1", cat(
                zeros(6), b(0, 1),
                zeros(16),
                u16(w), u16(h),
                u32(0x00480000), u32(0x00480000),
                u32(0), u16(1), zeros(32),
                b(0x00, 0x18), b(0xFF, 0xFF),
                avcC));
        byte[] stsd = box("stsd", cat(u32(0), u32(1), avc1));
        byte[] stbl = box("stbl", cat(
                stsd,
                box("stts", cat(u32(0), u32(0))),
                box("stsc", cat(u32(0), u32(0))),
                box("stsz", cat(u32(0), u32(0), u32(0))),
                box("stco", cat(u32(0), u32(0)))));
        byte[] minf = box("minf", cat(vmhd, dinf, stbl));
        byte[] mdia = box("mdia", cat(mdhd, hdlr, minf));
        byte[] trak = box("trak", cat(tkhd, mdia));
        byte[] trex = box("trex", cat(u32(0), u32(1), u32(1), u32(0), u32(0), u32(0)));
        byte[] moov = box("moov", cat(mvhd, trak, box("mvex", trex)));
        return cat(ftyp, moov);
    }

    /** Un fragmento: moof (metadatos) + mdat (el cuadro, con NALs de longitud delante). */
    private byte[] buildFragment(long baseDts, int dur, byte[] sample, boolean key) {
        byte[] mfhd = box("mfhd", cat(u32(0), u32((int) (++seq))));
        byte[] tfhd = box("tfhd", cat(u32(0x00020000), u32(1)));   // base = inicio del moof
        byte[] tfdt = box("tfdt", cat(u32(0x01000000), u64(baseDts)));
        int flags = key ? 0x02000000 : 0x01010000;
        byte[] trun0 = box("trun", cat(
                u32(0x00000701), u32(1), u32(0),
                u32(dur), u32(sample.length), u32(flags)));
        byte[] moof = box("moof", cat(mfhd, box("traf", cat(tfhd, tfdt, trun0))));
        int dataOffset = moof.length + 8;   // el mdat empieza justo despues del moof
        byte[] trun = box("trun", cat(
                u32(0x00000701), u32(1), u32(dataOffset),
                u32(dur), u32(sample.length), u32(flags)));
        moof = box("moof", cat(mfhd, box("traf", cat(tfhd, tfdt, trun))));
        return cat(moof, box("mdat", sample));
    }
}
