package org.camferl;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.util.Locale;

/**
 * Registra el giroscopio a la maxima frecuencia disponible mientras se graba
 * video, para estabilizar despues en el ordenador (Gyroflow -> DaVinci).
 *
 * Formato del CSV (sin cabecera, para que Gyroflow lo lea directo):
 *     t_segundos,gyro_x_rad_s,gyro_y_rad_s,gyro_z_rad_s
 * t=0 es el instante de pulsar grabar (SystemClock.elapsedRealtimeNanos).
 * Ejes: los del sensor del telefono (X derecha, Y arriba, Z hacia el usuario).
 */
public class GyroLog implements SensorEventListener {

    private static final String TAG = "CamFerL";
    private static final long FLUSH_NS = 500_000_000L; // volcar a disco cada 0,5 s

    private final SensorManager sm;
    private final Sensor gyro;
    private volatile float maxMag;
    private volatile long overCount;

    private BufferedWriter out;
    private File file;
    private long t0Ns;
    private long lastFlush;
    private volatile long count;
    private volatile boolean running;

    public GyroLog(Context ctx) {
        sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        gyro = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
    }

    public boolean available() {
        return gyro != null;
    }

    public String sensorName() {
        return gyro == null ? "-" : gyro.getName();
    }

    /** Frecuencia maxima teorica del sensor, en Hz (informativo). */
    public int maxHz() {
        if (gyro == null || gyro.getMinDelay() <= 0) return 0;
        return Math.round(1_000_000f / gyro.getMinDelay());
    }

    public long samples() {
        return count;
    }

    /** Magnitud maxima registrada (rad/s): pico de sacudida de la toma. */
    public float maxMagnitudeRadS() {
        return maxMag;
    }

    /** Muestras por encima de 0,5 rad/s (sacudidas fuertes). */
    public long overThresholdSamples() {
        return overCount;
    }

    public boolean isRunning() {
        return running;
    }

    public File file() {
        return file;
    }

    public boolean start(File f) {
        if (gyro == null) return false;
        try {
            file = f;
            File dir = f.getParentFile();
            if (dir != null) dir.mkdirs();
            out = new BufferedWriter(new FileWriter(f, false), 1 << 16);
            count = 0;
            maxMag = 0f;
            overCount = 0;
            t0Ns = SystemClock.elapsedRealtimeNanos();
            lastFlush = t0Ns;
            running = true;
            // SENSOR_DELAY_FASTEST suele dar 200-400 Hz en este sensor;
            // pedimos explicitamente el minimo del sensor cuando lo conocemos.
            int periodUs = SensorManager.SENSOR_DELAY_FASTEST;
            if (gyro.getMinDelay() > 0) periodUs = Math.max(1000, gyro.getMinDelay());
            sm.registerListener(this, gyro, periodUs);
            Log.i(TAG, "giroscopio: " + gyro.getName() + " · " + maxHz() + " Hz · "
                    + f.getAbsolutePath());
            return true;
        } catch (Exception e) {
            Log.w(TAG, "no pude abrir el csv del giroscopio", e);
            running = false;
            return false;
        }
    }

    public void stop() {
        if (!running) return;
        running = false;
        try {
            sm.unregisterListener(this, gyro);
        } catch (Exception ignored) { }
        try {
            if (out != null) {
                out.flush();
                out.close();
            }
        } catch (Exception ignored) { }
        out = null;
        Log.i(TAG, "giroscopio: " + count + " muestras guardadas");
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (!running || out == null) return;
        if (e.sensor.getType() != Sensor.TYPE_GYROSCOPE) return;
        if (e.values.length < 3) return;
        long now = e.timestamp;
        double t = (now - t0Ns) / 1e9;
        float m2 = e.values[0] * e.values[0] + e.values[1] * e.values[1]
                + e.values[2] * e.values[2];
        float mag = (float) Math.sqrt(m2);
        if (mag > maxMag) maxMag = mag;
        if (mag > 0.5f) overCount++;   // sacudida: > ~29 grados/s
        try {
            out.write(String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f%n",
                    t, e.values[0], e.values[1], e.values[2]));
            count++;
            if (now - lastFlush > FLUSH_NS) {
                out.flush();
                lastFlush = now;
            }
        } catch (Exception ex) {
            running = false;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
