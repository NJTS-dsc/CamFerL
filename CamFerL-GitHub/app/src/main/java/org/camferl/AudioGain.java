package org.camferl;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;

/**
 * Sube el volumen del audio de un MP4 ya grabado, sin tocar el video: el video
 * se copia bit a bit (HEVC 4K intacto) y solo se decodifica y reencoda el AAC
 * con la ganancia pedida, asi el sonido queda dentro del archivo y no hay que
 * subirlo a mano en DaVinci.
 *
 * MediaRecorder no tiene control de ganancia, por eso el arreglo va despues de
 * grabar. Si algo falla se deja el archivo original como estaba.
 */
public class AudioGain {

    private static final String TAG = "CamFerLGain";
    private static final int AUDIO_BITRATE = 192_000;

    /** Amplifica en el sitio (mismo nombre de archivo). true si lo consiguio. */
    public static boolean apply(File src, int gainDb) {
        if (src == null || !src.exists() || gainDb == 0) return false;
        File out = new File(src.getParentFile(), src.getName().replace(".mp4", "_gain.mp4"));
        if (out.exists() && !out.delete()) return false;
        boolean ok;
        try {
            ok = transcode(src, out, gainDb);
        } catch (Exception e) {
            Log.w(TAG, "amplificar audio", e);
            ok = false;
        }
        if (!ok) {
            out.delete();
            return false;
        }
        // se reemplaza el original: mismo nombre, los sidecars del giro siguen valiendo
        File backup = new File(src.getParentFile(), src.getName() + ".orig");
        if (!src.renameTo(backup)) { out.delete(); return false; }
        if (!out.renameTo(src)) {
            backup.renameTo(src);
            out.delete();
            return false;
        }
        backup.delete();
        return true;
    }

    private static boolean transcode(File src, File out, int gainDb) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        MediaCodec dec = null, enc = null;
        try {
            ex.setDataSource(src.getAbsolutePath());
            int vIdx = -1, aIdx = -1;
            MediaFormat vFmt = null, aFmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (mime.startsWith("video/") && vIdx < 0) { vIdx = i; vFmt = f; }
                else if (mime.startsWith("audio/") && aIdx < 0) { aIdx = i; aFmt = f; }
            }
            if (vIdx < 0 || aIdx < 0 || vFmt == null || aFmt == null) return false;

            int sr = aFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int ch = aFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);

            dec = MediaCodec.createDecoderByType(aFmt.getString(MediaFormat.KEY_MIME));
            dec.configure(aFmt, null, null, 0);
            dec.start();

            MediaFormat encFmt = MediaFormat.createAudioFormat("audio/mp4a-latm", sr, ch);
            encFmt.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            encFmt.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE);
            encFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
            enc = MediaCodec.createEncoderByType("audio/mp4a-latm");
            enc.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();

            // --- fase 1: PCM del decodificador -> ganancia -> AAC en memoria
            ArrayList<byte[]> chunks = new ArrayList<>();
            ArrayList<Long> pts = new ArrayList<>();
            MediaFormat[] encOut = new MediaFormat[1];
            ex.selectTrack(aIdx);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            int guard = 0;
            while (!outDone && guard++ < 200000) {
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(ii);
                        int size = ib == null ? -1 : ex.readSampleData(ib, 0);
                        if (size < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            dec.queueInputBuffer(ii, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 10000);
                if (oi >= 0) {
                    ByteBuffer pcm = dec.getOutputBuffer(oi);
                    if (pcm != null && info.size > 1) {
                        // el buffer del decodificador es de solo lectura: se copia
                        pcm.position(info.offset);
                        pcm.limit(info.offset + info.size);
                        byte[] raw = new byte[info.size];
                        pcm.get(raw);
                        amplify(raw, gainDb);
                        feed(enc, raw, info.presentationTimeUs);
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    dec.releaseOutputBuffer(oi, false);
                    drain(enc, chunks, pts, encOut);
                    if (eos) outDone = true;
                }
            }
            // cierre del encoder
            int ii = enc.dequeueInputBuffer(50000);
            if (ii >= 0) enc.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            for (int i = 0; i < 2000; i++) {
                if (drain(enc, chunks, pts, encOut)) break;
                Thread.sleep(5);
            }
            if (chunks.isEmpty() || encOut[0] == null) return false;

            // --- fase 2: muxer con el video copiado y el audio ya amplificado
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vTrack = mux.addTrack(vFmt);
            int aTrack = mux.addTrack(encOut[0]);
            mux.start();

            ex.selectTrack(vIdx);
            ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            ByteBuffer vbuf = ByteBuffer.allocateDirect(2 << 20);
            MediaCodec.BufferInfo vbi = new MediaCodec.BufferInfo();
            while (true) {
                int size = ex.readSampleData(vbuf, 0);
                if (size < 0) break;
                vbi.offset = 0;
                vbi.size = size;
                vbi.presentationTimeUs = ex.getSampleTime();
                vbi.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                mux.writeSampleData(vTrack, vbuf, vbi);
                ex.advance();
            }

            MediaCodec.BufferInfo abi = new MediaCodec.BufferInfo();
            for (int i = 0; i < chunks.size(); i++) {
                byte[] b = chunks.get(i);
                ByteBuffer bb = ByteBuffer.allocateDirect(b.length);
                bb.put(b);
                bb.position(0);
                abi.offset = 0;
                abi.size = b.length;
                abi.presentationTimeUs = pts.get(i);
                abi.flags = 0;
                mux.writeSampleData(aTrack, bb, abi);
            }
            mux.stop();
            return true;
        } finally {
            try { if (mux != null) mux.release(); } catch (Exception ignored) { }
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) { }
            try { if (enc != null) { enc.stop(); enc.release(); } } catch (Exception ignored) { }
            try { ex.release(); } catch (Exception ignored) { }
        }
    }

    /** PCM 16 bits little endian: se multiplica muestra a muestra y se recorta. */
    private static void amplify(byte[] pcm, int gainDb) {
        float g = (float) Math.pow(10, gainDb / 20.0);
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            int s = (pcm[i] & 0xff) | (pcm[i + 1] << 8);
            int v = Math.round(s * g);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            pcm[i] = (byte) (v & 0xff);
            pcm[i + 1] = (byte) ((v >> 8) & 0xff);
        }
    }

    private static void feed(MediaCodec enc, byte[] data, long ptsUs) throws Exception {
        int idx = -1;
        for (int i = 0; i < 2000 && idx < 0; i++) idx = enc.dequeueInputBuffer(5000);
        if (idx < 0) throw new IllegalStateException("encoder de audio sin entrada libre");
        ByteBuffer ib = enc.getInputBuffer(idx);
        if (ib == null) throw new IllegalStateException("buffer de entrada nulo");
        ib.clear();
        ib.put(data);
        enc.queueInputBuffer(idx, 0, data.length, ptsUs, 0);
    }

    /** Recoge los AAC ya codificados. true cuando el encoder termino. */
    private static boolean drain(MediaCodec enc, ArrayList<byte[]> chunks,
                                 ArrayList<Long> pts, MediaFormat[] fmt) {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        while (true) {
            int oi = enc.dequeueOutputBuffer(bi, 0);
            if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) return false;
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                fmt[0] = enc.getOutputFormat();
                continue;
            }
            if (oi < 0) continue;
            ByteBuffer ob = enc.getOutputBuffer(oi);
            if (ob != null && bi.size > 0 && (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                byte[] b = new byte[bi.size];
                ob.position(bi.offset);
                ob.limit(bi.offset + bi.size);
                ob.get(b);
                chunks.add(b);
                pts.add(bi.presentationTimeUs);
            }
            boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            enc.releaseOutputBuffer(oi, false);
            if (eos) return true;
        }
    }
}
