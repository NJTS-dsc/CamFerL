package org.camferl;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;

/**
 * Mide el nivel del microfono mientras NO se graba (en espera): asi la barra
 * del HUD ensena en vivo lo que entra por el micro elegido (el del movil, un
 * USB, un jack...) y se ve si un micro externo esta conectado antes de pulsar
 * REC. Durante la grabacion el nivel sale del propio MediaRecorder
 * (CameraEngine.getAudioLevel) y este hilo se para para no pelear por el micro.
 */
public class MicMeter {

    public interface Listener {
        /** level: 0-32767 (pico suavizado) · device: nombre legible de la entrada */
        void onLevel(int level, String device);
        /** No se pudo escuchar el micro (sin permiso, ocupado...): texto corto para la barra. */
        void onUnavailable(String reason);
    }

    private final Context ctx;
    private final Handler ui;
    private final Listener listener;
    private volatile int gen = 0;
    private AudioRecord rec;
    private Thread thread;
    private int source = MediaRecorder.AudioSource.CAMCORDER;
    private int deviceId = -1;

    public MicMeter(Context ctx, Handler ui, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.ui = ui;
        this.listener = listener;
    }

    public synchronized boolean isRunning() {
        return thread != null && thread.isAlive();
    }

    /** Arranca (o reinicia) la escucha con esa fuente de audio. */
    public synchronized void start(int src) {
        start(src, -1);
    }

    /** Como start(src), pero fijando el micro por su id (-1 = el que elija el sistema). */
    public synchronized void start(int src, int devId) {
        stopInternal();
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ui.post(() -> listener.onUnavailable("SIN MIC"));
            return;
        }
        source = src;
        deviceId = devId;
        final int my = ++gen;
        thread = new Thread(() -> loop(my), "CamFerL-micmeter");
        thread.setDaemon(true);
        thread.start();
    }

    /** Para la escucha y suelta el micro. Seguro aunque no este corriendo. */
    public synchronized void stop() {
        stopInternal();
    }

    private void stopInternal() {
        gen++;
        AudioRecord r = rec;
        rec = null;
        if (r != null) {
            // stop() desbloquea el read() del hilo para que salga ya
            try {
                if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) r.stop();
            } catch (Exception ignored) { }
        }
        Thread t = thread;
        thread = null;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void loop(int my) {
        if (my != gen) return;
        AudioRecord r = null;
        try {
            int sr = 48000;
            int min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) min = 8192;
            int bufBytes = Math.max(min, 8192);
            AudioDeviceInfo pref = AudioInputs.findById(ctx, deviceId);
            r = open(source, sr, bufBytes, pref);
            if (r == null && source == MediaRecorder.AudioSource.UNPROCESSED) {
                // UNPROCESSED no existe en todos los telefonos: se prueba voz
                r = open(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, bufBytes, pref);
            }
            if (r == null && source != MediaRecorder.AudioSource.MIC) {
                r = open(MediaRecorder.AudioSource.MIC, sr, bufBytes, pref);
            }
            if (r == null) {
                if (my == gen) ui.post(() -> {
                    if (my == gen) listener.onUnavailable("SIN MIC");
                });
                return;
            }
            if (my != gen) return;   // el finally lo suelta
            rec = r;
            short[] buf = new short[1024];
            // getRoutedDevice() puede dar null al principio o en algunos HAL:
            // se parte del micro elegido o de la mejor entrada que anuncia el sistema
            String device = pref != null ? AudioInputs.name(ctx, deviceId) : inputName();
            if (device == null || device.isEmpty()) device = inputName();
            float smooth = 0f;
            long last = 0;
            while (my == gen) {
                int n = r.read(buf, 0, buf.length);
                if (n <= 0) break;   // parado o micro perdido
                int peak = 0;
                for (int i = 0; i < n; i++) {
                    int v = Math.abs((int) buf[i]);
                    if (v > peak) peak = v;
                }
                // sube al instante, baja suave: se ve mejor el nivel real
                smooth = Math.max(peak, smooth * 0.80f);
                long now = System.currentTimeMillis();
                if (now - last >= 70) {
                    last = now;
                    AudioDeviceInfo di = r.getRoutedDevice();
                    if (di != null) {
                        String d = MicTest.deviceName(di);
                        if (d != null && !d.isEmpty()) device = d;
                    }
                    final int lv = Math.round(smooth);
                    final String dv = device;
                    ui.post(() -> {
                        if (my == gen) listener.onLevel(lv, dv);
                    });
                }
            }
        } catch (Exception e) {
            if (my == gen) ui.post(() -> {
                if (my == gen) listener.onUnavailable("SIN MIC");
            });
        } finally {
            if (rec == r) rec = null;
            try {
                if (r != null) {
                    if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) r.stop();
                    r.release();
                }
            } catch (Exception ignored) { }
        }
    }

    /**
     * Mejor entrada disponible segun el sistema: externa (USB, jack, BT) manda
     * sobre la del movil. Es solo para la etiqueta de la barra.
     */
    private String inputName() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return "";
            String best = "";
            int bestRank = -1;
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                int rank;
                switch (d.getType()) {
                    case AudioDeviceInfo.TYPE_USB_DEVICE:
                    case AudioDeviceInfo.TYPE_USB_HEADSET: rank = 4; break;
                    case AudioDeviceInfo.TYPE_WIRED_HEADSET: rank = 3; break;
                    case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                    case AudioDeviceInfo.TYPE_BLE_HEADSET: rank = 2; break;
                    case AudioDeviceInfo.TYPE_BUILTIN_MIC: rank = 1; break;
                    default: rank = 0;
                }
                if (rank > bestRank) {
                    bestRank = rank;
                    best = MicTest.deviceName(d);
                }
            }
            return best;
        } catch (Exception e) {
            return "";
        }
    }

    private static AudioRecord open(int src, int sr, int bufBytes, AudioDeviceInfo pref) {
        AudioRecord r = null;
        try {
            r = new AudioRecord(src, sr, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                if (pref != null) {
                    try { r.setPreferredDevice(pref); } catch (Exception ignored) { }
                }
                r.startRecording();
                if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return r;
            }
        } catch (SecurityException ignored) {
            // sin permiso de microfono: open() devuelve null
        } catch (Exception ignored) { }
        try {
            if (r != null) r.release();
        } catch (Exception ignored) { }
        return null;
    }
}
