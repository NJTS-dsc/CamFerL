package org.camferl;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.os.Handler;

/**
 * Mide 4 segundos de micro sin grabar video: sirve para ver que entrada se esta
 * usando (el del movil, un USB, un jack o un Bluetooth) y a que nivel llega, y
 * asi decidir si hace falta ganancia antes de empezar la toma.
 */
public class MicTest {

    public interface Result {
        /** device: nombre legible · peak: 0-32767 · rms: 0-32767 */
        void done(String device, int peak, int rms);
    }

    public static String deviceName(AudioDeviceInfo di) {
        if (di == null) return "sin entrada";
        String kind;
        switch (di.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: kind = "micro del movil"; break;
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET: kind = "USB"; break;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: kind = "jack"; break;
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: kind = "Bluetooth"; break;
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST: kind = "Bluetooth LE"; break;
            default: kind = "entrada " + di.getType();
        }
        CharSequence p = di.getProductName();
        return kind + (p == null || p.length() == 0 ? "" : " (" + p + ")");
    }

    /** Lista de entradas que ve el sistema (USB, jack, Bluetooth, la del movil). */
    private static String inputsList(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(deviceName(d));
            }
        } catch (Exception ignored) { }
        return sb.length() == 0 ? "sin entrada" : sb.toString();
    }

    public static void run(Context ctx, int source, final Handler ui, final Result cb) {
        run(ctx, source, -1, ui, cb);
    }

    /** Como run(ctx, source...), pero escuchando el micro con ese id (-1 = automatico). */
    public static void run(Context ctx, int source, int deviceId, final Handler ui, final Result cb) {
        // AudioRecord sin RECORD_AUDIO lanzaria SecurityException: se avisa y listo.
        // (testMic() ya lo comprueba, pero run() es publica y debe ser segura sola.)
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ui.post(() -> cb.done("sin permiso de microfono", 0, 0));
            return;
        }
        new Thread(() -> {
            String device = "sin entrada";
            int peak = 0;
            double sum = 0;
            long n = 0;
            AudioRecord rec = null;
            try {
                int sr = 48000;
                int min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) min = 8192;
                AudioDeviceInfo pref = AudioInputs.findById(ctx, deviceId);
                rec = open(source, sr, Math.max(min, 8192), pref);
                if (rec == null && source == android.media.MediaRecorder.AudioSource.UNPROCESSED) {
                    // "plano" no existe en todos los telefonos: se prueba voz
                    rec = open(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
                            sr, Math.max(min, 8192), pref);
                }
                if (rec == null) {
                    throw new IllegalStateException("micro ocupado");
                }
                device = pref != null ? deviceName(pref) : inputsList(ctx);
                short[] buf = new short[2048];
                long end = System.currentTimeMillis() + 4000;
                while (System.currentTimeMillis() < end) {
                    int r = rec.read(buf, 0, buf.length);
                    if (r <= 0) continue;
                    // getRoutedDevice suele dar null hasta que corren las muestras
                    AudioDeviceInfo di = rec.getRoutedDevice();
                    if (di != null) device = deviceName(di);
                    for (int i = 0; i < r; i++) {
                        int v = Math.abs(buf[i]);
                        if (v > peak) peak = v;
                        sum += (double) buf[i] * buf[i];
                        n++;
                    }
                }
            } catch (SecurityException e) {
                device = device + " (sin permiso de microfono)";
            } catch (Exception e) {
                device = device + " (no pude abrirlo)";
            } finally {
                try {
                    if (rec != null) {
                        rec.stop();
                        rec.release();
                    }
                } catch (Exception ignored) { }
            }
            final String d = device;
            final int p = peak;
            final int rms = n > 0 ? (int) Math.sqrt(sum / n) : 0;
            ui.post(() -> cb.done(d, p, rms));
        }, "CamFerL-mictest").start();
    }

    private static AudioRecord open(int source, int sr, int bufBytes, AudioDeviceInfo pref) {
        AudioRecord r = null;
        try {
            r = new AudioRecord(source, sr, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                if (pref != null) {
                    try { r.setPreferredDevice(pref); } catch (Exception ignored) { }
                }
                r.startRecording();
                if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return r;
            }
        } catch (SecurityException ignored) {
            // sin permiso de microfono: open() devuelve null y quien llama avisa
        } catch (Exception ignored) { }
        try {
            if (r != null) r.release();
        } catch (Exception ignored) { }
        return null;
    }

    /** dBFS de un nivel 0-32767, ya formateado (-18, -6...). */
    public static String dbfs(int level) {
        if (level <= 0) return "--";
        double db = 20 * Math.log10(level / 32767.0);
        return String.format(java.util.Locale.US, "%.0f", db);
    }
}
