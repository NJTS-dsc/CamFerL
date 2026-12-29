package org.camferl;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.DngCreator;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.TonemapCurve;
import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaMetadataRetriever;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Rational;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Motor Camera2: preview, captura JPEG/DNG y controles manuales
 * (exposicion, ISO, enfoque, balance de blancos, zoom, OIS).
 */
public class CameraEngine {

    public static final String TAG = "CamFerL";

    public interface Listener {
        void onReady(CameraEngine engine);
        void onError(String message);
        void onSaved(String path, boolean raw);
        void onStatus(String message);
        void onProbe(String report);
        void onRecording(boolean started, int width, int height, long gyroSamples);
        void onVideoSaved(String name, long bytes, int gyroSamples);
    }

    public static class Settings {
        public boolean manualAe = false;
        // 0 = AF-C continuo, 1 = AF-S (enfoca al tocar), 2 = infinito, 3 = manual
        public int afMode = AF_CONTINUOUS;
        public boolean manualWb = false;
        public boolean ois = false;
        public boolean eis = false;
        public boolean recordGyro = true;
        public boolean slowMo720 = false;   // sesion de alta velocidad 720p120
        public boolean gradingFlat = false; // matriz identidad con ganancias fijadas (plano tipo RAW)
        public int toneCurveMode = 0;       // 0=HAL, 1=suave (rolloff), 2=plana; solo MANUAL_POST
        public int storageTarget = 0;        // 0 = memoria interna, 1 = tarjeta SD
        public int blockMinutes = 10;        // corta y abre otra parte cada X min (0 = sin bloques)
        public boolean torch = false;        // flash encendido fijo (linterna) para video
        public boolean hevc = true;          // H.265: misma calidad con menos bitrate
        public boolean recordAudio = false;  // video puro: sin pista de audio (ahorra ~58 MB/h)
        public int audioSource = MediaRecorder.AudioSource.CAMCORDER; // de donde entra el sonido
        public int audioGainDb = 0;          // 0 = sin tocar; el resto se aplica al MP4 al guardar
        public int audioBitrate = 128_000;   // bits/s de la pista AAC (128k, 192k o 256k)
        public int audioDeviceId = -1;       // micro fijo (AudioDeviceInfo.getId); -1 = el que elija el sistema
        public boolean cleanImage = true;    // sin reduccion de ruido ni sobreenfoque del HAL
        public int videoFps = 30;
        public int bitrateMbps = 0;          // 0 = automatico
        public RggbChannelVector lockedGains = null; // WB fijado a las ganancias medidas
        public boolean useLockedGains = false;
        public long exposureNs = 8_000_000L; // 1/125 s
        public int iso = 100;
        public float focusDiopters = 0f;     // 0 = infinito
        public int kelvin = 5200;
        public float tint = 0f;
        public int evSteps = 0;
        public float zoom = 1f;
    }

    private final Activity activity;
    private final PreviewTextureView textureView;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread;
    private final Handler cam;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private CameraManager manager;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader jpegReader;
    private ImageReader rawReader;
    private SurfaceTexture surfaceTexture;
    private Surface previewSurface;
    private CameraCharacteristics chars;
    private String cameraId;
    private Size previewSize;
    private int suppressReadyCount = 0;
    private volatile boolean wantPreview43 = false;
    private volatile boolean want720pPreview = false;
    private boolean hsPreviewFallback = false;
    private volatile long lastFrameMs = 0;
    private int reopenAttempts = 0;
    private int pendingAfterReopen = 0;   // 1 = sesion preview, 2 = sesion de grabacion
    private boolean pendingRecordWithAudio = false;
    private Size jpegSize;
    private Size rawSize;
    private Rect activeArray;
    private int sensorOrientation = 90;
    private int deviceRotation = 0;
    private boolean opening = false;
    private boolean rawEnabled = false;
    private boolean rawFailedOnce = false;
    private volatile boolean stopping = false;
    private MeteringRectangle[] afRegions;
    private MeteringRectangle[] aeRegions;
    private long afUnfocusedSince = 0L, lastAfNudge = 0L;
    private Runnable pendingApply;
    private TotalCaptureResult lastStillResult;
    private Image pendingRaw;

    // --- claves privadas de Samsung (balance de blancos en Kelvin) ---
    public static final CaptureRequest.Key<Integer> K_SAM_COLOR_TEMP =
            new CaptureRequest.Key<>("samsung.android.control.colorTemperature", Integer.class);
    public static final CaptureRequest.Key<Integer> K_SAM_WB_LEVEL =
            new CaptureRequest.Key<>("samsung.android.control.wbLevel", Integer.class);
    public static final CaptureResult.Key<Integer> R_SAM_COLOR_TEMP =
            new CaptureResult.Key<>("samsung.android.control.colorTemperature", Integer.class);
    public static final CaptureResult.Key<Integer> R_SAM_WB_LEVEL =
            new CaptureResult.Key<>("samsung.android.control.wbLevel", Integer.class);
    private static final CameraCharacteristics.Key<int[]> C_SAM_COLOR_TEMP_RANGE =
            new CameraCharacteristics.Key<>("samsung.android.control.colorTemperatureRange", int[].class);
    private static final CameraCharacteristics.Key<int[]> C_SAM_WB_LEVEL_RANGE =
            new CameraCharacteristics.Key<>("samsung.android.control.wbLevelRange", int[].class);

    private volatile TotalCaptureResult lastPreviewResult;
    private final StringBuilder probeOut = new StringBuilder();
    private boolean probing = false;
    private volatile String probeTag = null;
    private boolean vendorWbOk = false;
    private boolean gainsWbOk = false;
    private volatile double[] stAuto, stAeLong, stAeFast, stWb2800, stWb9000, stFocusInf, stFocusMacro;
    private volatile double[] stWarm, stCool, stInc, stDay;
    private volatile Long probeLongExp = null;

    // --- video ---
    private MediaRecorder recorder;
    private Surface recorderSurface;
    private volatile boolean recording = false;
    private File videoTmp;
    private volatile boolean lastHadAudio = false;
    private long recStartMs;
    private Size videoSize;
    public static final int AF_CONTINUOUS = 0;
    public static final int AF_SINGLE = 1;
    public static final int AF_INFINITY = 2;
    public static final int AF_MANUAL = 3;

    private GyroLog gyro;
    private File gyroFile;
    private int gyroDisplayRot = -1;
    private String lastGyroOrientation = "";
    private int gyroSamples = 0;
    private volatile String lastVideoName;
    public boolean lastSavedToSd = false;   // donde acabó de guardarse el ultimo video
    public int chainPart = 0;               // 0 = grabacion normal; 1.. = parte de una cadena
    private final java.util.List<Uri> chainUris = new java.util.ArrayList<>();
    private String chainBase = "";
    private boolean audioGranted = false;
    private int lastVideoW = 1920, lastVideoH = 1080;

    public final Settings settings = new Settings();

    public CameraEngine(Activity activity, PreviewTextureView view, Listener listener) {
        this.activity = activity;
        this.textureView = view;
        this.listener = listener;
        this.thread = new HandlerThread("CamFerL-camera");
        this.thread.start();
        this.cam = new Handler(thread.getLooper());
        this.gyro = new GyroLog(activity);
        // vigilante del preview: si no llegan frames, reabrir la camara
        cam.postDelayed(new Runnable() {
            @Override
            public void run() {
                checkPreviewWatchdog();
                cam.postDelayed(this, 2000);
            }
        }, 2000);
    }

    private void checkPreviewWatchdog() {
        if (stopping || recording || device == null || previewSurface == null) return;
        long last = lastFrameMs;
        if (last == 0 || SystemClock.uptimeMillis() - last < 2500) return;
        Log.w(TAG, "preview congelado: reabriendo camara");
        lastFrameMs = SystemClock.uptimeMillis();
        reopenDeviceFor(1, false);
    }

    private final CameraDevice.StateCallback deviceCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice d) {
            if (stopping) {
                d.close();
                device = null;
                opening = false;
                return;
            }
            device = d;
            reopenAttempts = 0;
            if (pendingAfterReopen == 2) {
                pendingAfterReopen = 0;
                createRecordSession(pendingRecordWithAudio);
            } else {
                pendingAfterReopen = 0;
                createSession();
            }
        }

        @Override
        public void onDisconnected(CameraDevice d) {
            d.close();
            device = null;
            opening = false;
            fail("Camara desconectada");
        }

        @Override
        public void onError(CameraDevice d, int code) {
            d.close();
            device = null;
            opening = false;
            fail("Error de camara: " + code);
            // el HAL puede dejar el dispositivo en estado de error (p. ej.
            // al drenar una sesion de alta velocidad): reabrir la camara
            // para que el preview no quede muerto hasta reiniciar la app
            if (!stopping && reopenAttempts < 3) {
                reopenAttempts++;
                cam.postDelayed(() -> {
                    if (!stopping) start();
                }, 400);
            }
        }
    };

    // ------------------------------------------------------------------ ciclo de vida

    public void setSurface(SurfaceTexture st) {
        surfaceTexture = st;
        if (st != null && previewSize != null) {
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
        }
    }

    public void start() {
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        SurfaceTexture st = textureView.getSurfaceTexture();
        if (st != null) surfaceTexture = st;
        if (surfaceTexture == null) return;

        cam.post(() -> {
            if (device != null || opening) return;
            stopping = false;
            opening = true;
            try {
                manager = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
                cameraId = chooseCamera(manager);
                if (cameraId == null) {
                    fail("No encuentro ninguna camara");
                    return;
                }
                chars = manager.getCameraCharacteristics(cameraId);
                Integer so = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
                sensorOrientation = so == null ? 90 : so;
                activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                jpegSize = pickJpegSize();
                rawSize = hasCap(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) ? pickRawSize() : null;
                Log.i(TAG, "fps disponibles: " + fpsRangesText());
                Log.i(TAG, "tamanos de video: " + videoSizesText());
                previewSize = pickPreviewSize();
                surfaceTexture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                previewSurface = new Surface(surfaceTexture);

                final Size ps = previewSize;
                main.post(() -> {
                    textureView.setPreviewRotation(getPreviewRotation());
                    textureView.setPreviewSize(ps);
                    listener.onStatus("Abriendo camara...");
                });

                manager.openCamera(cameraId, deviceCallback, cam);
            } catch (Exception e) {
                fail("No se pudo abrir: " + e.getMessage());
            }
        });
    }

    public void stop() {
        stopping = true;
        probing = false;
        if (recording) {
            cam.post(() -> {
                try {
                    if (recorder != null) recorder.stop();
                } catch (Exception ignored) { }
                if (gyro != null) gyro.stop();
                cleanupRecorder();
                recording = false;
            });
        }
        cam.post(() -> {
            try {
                closeSessionSafe();
            } catch (Exception ignored) {}
            try {
                if (device != null) {
                    device.close();
                    device = null;
                }
            } catch (Exception ignored) {}
            closeReaders();
            if (previewSurface != null) {
                previewSurface.release();
                previewSurface = null;
            }
            opening = false;
            rawFailedOnce = false;
        });
    }

    private void closeReaders() {
        if (jpegReader != null) {
            jpegReader.close();
            jpegReader = null;
        }
        if (rawReader != null) {
            rawReader.close();
            rawReader = null;
        }
    }

    // ------------------------------------------------------------------ configuracion

    private String chooseCamera(CameraManager m) throws Exception {
        String best = null;
        int bestScore = -1;
        // Respaldo para tablets/Chromebooks que solo tienen camara frontal.
        String front = null;
        int frontScore = -1;
        for (String id : m.getCameraIdList()) {
            CameraCharacteristics c = m.getCameraCharacteristics(id);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            int score = cameraScore(c);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                if (score > bestScore) {
                    bestScore = score;
                    best = id;
                }
            } else if (facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT) {
                if (score > frontScore) {
                    frontScore = score;
                    front = id;
                }
            }
        }
        return best != null ? best : front;
    }

    private static int cameraScore(CameraCharacteristics c) {
        int score = 0;
        Integer level = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
        if (level != null) score += level;
        int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (caps != null) {
            for (int cap : caps) {
                if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) score += 20;
                if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING) score += 20;
                if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) score += 10;
            }
        }
        return score;
    }

    public boolean isFrontCamera() {
        if (chars == null) return false;
        Integer f = chars.get(CameraCharacteristics.LENS_FACING);
        return f != null && f == CameraCharacteristics.LENS_FACING_FRONT;
    }

    // ------------------------------------------------------------------ lentes traseras

    public static class LensInfo {
        public String id;
        public int score;
        public float equivFocal;
        String sig;
    }

    private float equivFocalOf(CameraCharacteristics c) {
        try {
            float[] fl = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            if (fl == null || fl.length == 0) return 0f;
            android.util.SizeF sz = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (sz != null && sz.getWidth() > 0) return fl[0] * 36f / sz.getWidth();
            return fl[0] * 6.5f;
        } catch (Exception e) {
            return 0f;
        }
    }

    public float equivFocalMm() {
        return chars == null ? 0f : equivFocalOf(chars);
    }

    private ColorSpaceTransform stdCcm;
    private String stdCcmForId;

    /**
     * Matriz de color estandar para el perfil plano: inversa de la matriz
     * del sensor (SENSOR_INFO_COLOR_TRANSFORM_1) compuesta con XYZ->sRGB,
     * filas normalizadas a suma 1 para que los neutros queden neutros.
     * Sin datos del HAL (o si la matriz no es invertible) cae a identidad.
     */
    private ColorSpaceTransform getStandardCcm() {
        if (stdCcm != null && cameraId != null && cameraId.equals(stdCcmForId)) return stdCcm;
        ColorSpaceTransform result = WbUtil.IDENTITY;
        try {
            ColorSpaceTransform fwd = chars == null ? null
                    : chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1);
            if (fwd != null) {
                double[][] m = new double[3][3];
                for (int i = 0; i < 3; i++) {
                    for (int j = 0; j < 3; j++) {
                        m[i][j] = fwd.getElement(i, j).doubleValue();
                    }
                }
                double[][] inv = invert3(m);
                if (inv != null) {
                    double[][] xyz2srgb = {
                            {3.2406, -1.5372, -0.4986},
                            {-0.9689, 1.8758, 0.0415},
                            {0.0557, -0.2040, 1.0570}};
                    Rational[] rats = new Rational[9];
                    for (int i = 0; i < 3; i++) {
                        double[] row = new double[3];
                        double sum = 0;
                        for (int j = 0; j < 3; j++) {
                            for (int k = 0; k < 3; k++) row[j] += xyz2srgb[i][k] * inv[k][j];
                            sum += row[j];
                        }
                        if (Math.abs(sum) < 1e-9) { rats = null; break; }
                        for (int j = 0; j < 3; j++) {
                            rats[i * 3 + j] = new Rational(
                                    (int) Math.round(row[j] / sum * 10000.0), 10000);
                        }
                    }
                    if (rats != null) result = new ColorSpaceTransform(rats);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "matriz estandar", e);
        }
        stdCcm = result;
        stdCcmForId = cameraId;
        return result;
    }

    private static double[][] invert3(double[][] m) {
        double det = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1])
                - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0])
                + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
        if (Math.abs(det) < 1e-12) return null;
        double[][] inv = new double[3][3];
        inv[0][0] = (m[1][1] * m[2][2] - m[1][2] * m[2][1]) / det;
        inv[0][1] = (m[0][2] * m[2][1] - m[0][1] * m[2][2]) / det;
        inv[0][2] = (m[0][1] * m[1][2] - m[0][2] * m[1][1]) / det;
        inv[1][0] = (m[1][2] * m[2][0] - m[1][0] * m[2][2]) / det;
        inv[1][1] = (m[0][0] * m[2][2] - m[0][2] * m[2][0]) / det;
        inv[1][2] = (m[0][2] * m[1][0] - m[0][0] * m[1][2]) / det;
        inv[2][0] = (m[1][0] * m[2][1] - m[1][1] * m[2][0]) / det;
        inv[2][1] = (m[0][1] * m[2][0] - m[0][0] * m[2][1]) / det;
        inv[2][2] = (m[0][0] * m[1][1] - m[0][1] * m[1][0]) / det;
        return inv;
    }

    /** Focal equivalente de la lente principal (base del factor de zoom). */
    public float mainEquivFocalMm() {
        List<LensInfo> lenses = backLenses();
        for (LensInfo li : lenses) {
            if (li.equivFocal >= 20 && li.equivFocal <= 35) return li.equivFocal;
        }
        return lenses.isEmpty() ? equivFocalMm() : lenses.get(0).equivFocal;
    }

    /**
     * Lentes traseras utilizables, deduplicadas: Samsung expone ids logicos
     * y fisicos del mismo sensor; se agrupan por focal equivalente + array
     * activo y se quedan con el id de mejor puntuacion. Orden: de la
     * focal mas larga (principal) a la mas angular.
     */
    public List<LensInfo> backLenses() {
        List<LensInfo> out = new ArrayList<>();
        try {
            if (manager == null) {
                manager = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
            }
            if (manager == null) return out;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics c = manager.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;
                LensInfo li = new LensInfo();
                li.id = id;
                Integer level = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                li.score = level == null ? 0 : level;
                int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
                if (caps != null) {
                    for (int cap : caps) {
                        if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) li.score += 20;
                        if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING) li.score += 20;
                        if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) li.score += 10;
                    }
                }
                li.equivFocal = equivFocalOf(c);
                Rect arr = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                li.sig = Math.round(li.equivFocal) + ":"
                        + (arr == null ? "" : arr.width() + "x" + arr.height());
                LensInfo dup = null;
                for (LensInfo o : out) if (o.sig.equals(li.sig)) dup = o;
                if (dup == null) out.add(li);
                else if (li.score > dup.score) {
                    out.remove(dup);
                    out.add(li);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "listar lentes", e);
        }
        out.sort((a, b) -> Float.compare(b.equivFocal, a.equivFocal));
        return out;
    }

    public int backLensCount() {
        return backLenses().size();
    }

    public String lensKind(float eq) {
        if (eq <= 0) return "Lente";
        if (eq < 20) return "Gran angular";
        if (eq <= 35) return "Principal";
        return "Tele/macro";
    }

    public String currentLensShort() {
        float eq = equivFocalMm();
        return lensKind(eq) + " \u00b7 " + Math.round(eq) + "mm";
    }

    public String currentLensLabel() {
        Size s = pickVideoSize(true, settings.videoFps, false);
        return currentLensShort() + (s == null ? "" : " \u00b7 v\u00eddeo "
                + s.getWidth() + "x" + s.getHeight());
    }

    public void cycleBackCamera() {
        cam.post(() -> {
            if (device == null || manager == null) return;
            if (recording) {
                main.post(() -> listener.onError("Para de grabar para cambiar de lente"));
                return;
            }
            List<LensInfo> lenses = backLenses();
            if (lenses.size() < 2) {
                main.post(() -> listener.onError(
                        "Este telefono expone una sola camara trasera utilizable"));
                return;
            }
            int idx = 0;
            for (int i = 0; i < lenses.size(); i++) {
                if (lenses.get(i).id.equals(cameraId)) idx = i;
            }
            switchToCamera(lenses.get((idx + 1) % lenses.size()).id);
        });
    }

    /** Cambia a una lente concreta por id (la usan las pastillas del zoom). */
    public void switchToLens(final String id) {
        cam.post(() -> {
            if (device == null || manager == null) return;
            if (recording) {
                main.post(() -> listener.onError("Para de grabar para cambiar de lente"));
                return;
            }
            if (id.equals(cameraId)) return;
            switchToCamera(id);
        });
    }

    private void switchToCamera(String id) {
        try {
            if (session instanceof CameraConstrainedHighSpeedCaptureSession) {
                try { session.abortCaptures(); } catch (Exception ignored) { }
                session = null;
            } else {
                closeSessionSafe();
            }
            if (device != null) { device.close(); device = null; }
            Size oldJpeg = jpegSize;
            Size oldRaw = rawSize;
            if (previewSurface != null) { previewSurface.release(); previewSurface = null; }
            opening = true;
            cameraId = id;
            chars = manager.getCameraCharacteristics(id);
            Integer so = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = so == null ? 90 : so;
            activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            jpegSize = pickJpegSize();
            rawSize = hasCap(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
                    ? pickRawSize() : null;
            if (rawSize == null) rawEnabled = false;
            // recrear el lector JPEG cuesta (buffers grandes): solo si cambia el tamano
            if (jpegReader != null && (oldJpeg == null || !oldJpeg.equals(jpegSize))) {
                jpegReader.close();
                jpegReader = null;
            }
            if (rawReader != null && (rawSize == null || oldRaw == null
                    || !oldRaw.equals(rawSize))) {
                rawReader.close();
                rawReader = null;
            }
            nrOffState = 0;
            edgeOffState = 0;
            previewSize = want720pPreview ? pickPreviewSize720()
                    : wantPreview43 ? pickPreviewSize43() : pickPreviewSize();
            videoSize = pickVideoSize(true, settings.videoFps, wantPreview43);
            if (surfaceTexture != null) {
                surfaceTexture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                previewSurface = new Surface(surfaceTexture);
            }
            final Size ps = previewSize;
            // la rotacion fina del preview la reaplica la actividad
            // (applyPreviewRotation): la formula generica de aqui dejaba
            // la imagen girada 90 grados en las demas lentes
            main.post(() -> textureView.setPreviewSize(ps));
            suppressReadyCount++;
            manager.openCamera(id, deviceCallback, cam);
            Log.i(TAG, "lente: " + currentLensLabel() + " (id " + id + ")");
        } catch (SecurityException e) {
            opening = false;
            fail("Sin permiso de camara para cambiar de lente");
        } catch (Exception e) {
            opening = false;
            fail("No pude cambiar de lente: " + e.getMessage());
        }
    }

    private Size pickJpegSize() {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return new Size(1920, 1080);
        Size[] sizes = map.getOutputSizes(ImageFormat.JPEG);
        if (sizes == null || sizes.length == 0) return new Size(1920, 1080);
        Size best = sizes[0];
        for (Size s : sizes) {
            if ((long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best;
    }

    private Size pickRawSize() {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return null;
        Size[] sizes = map.getOutputSizes(ImageFormat.RAW_SENSOR);
        if (sizes == null || sizes.length == 0) return null;
        Size best = sizes[0];
        for (Size s : sizes) {
            if ((long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best;
    }

    private Size pickPreviewSize() {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return new Size(1280, 720);
        Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
        if (sizes == null || sizes.length == 0) return new Size(1280, 720);
        // el preview debe tener el MISMO encuadre que el video (16:9)
        Size best = null;
        for (Size s : sizes) {
            if (s.getWidth() > 1920 || s.getHeight() > 1200) continue;
            double ar = (double) s.getWidth() / s.getHeight();
            if (Math.abs(ar - 16.0 / 9.0) > 0.02) continue;
            if (best == null || (long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) {
                best = s;
            }
        }
        if (best != null) return best;
        for (Size s : sizes) {
            if (s.getWidth() > 1920 || s.getHeight() > 1200) continue;
            if (best == null || (long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : sizes[0];
    }

    /** Preview 4:3 para grabar open gate: en pantalla se ve lo que se graba. */
    private Size pickPreviewSize43() {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return previewSize;
        Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
        if (sizes == null || sizes.length == 0) return previewSize;
        // En HAL debiles (p. ej. el MTK del A04) preview y grabador al mismo
        // tamano 1920x1440 saturan el pipeline: el stream del grabador moria
        // a los 9 frames (ENODEV) y recorder.stop() fallaba sin archivo.
        // Con grabacion open gate pequena se baja el preview a 1280x960; en
        // un sensor grande (4080x3060 del A16) el preview sigue a 1920x1440.
        long capPx = 1920L * 1440L;
        Size vs = videoSize;
        if (vs != null && (long) vs.getWidth() * vs.getHeight() <= 2560L * 1920L) {
            capPx = 1280L * 960L;
        }
        Size best = null;
        for (Size s : sizes) {
            double ar = (double) s.getWidth() / s.getHeight();
            if (Math.abs(ar - 4.0 / 3.0) > 0.02) continue;
            long px = (long) s.getWidth() * s.getHeight();
            if (px > capPx) continue;
            if (best == null || px > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : previewSize;
    }

    /**
     * Cambia el preview a 4:3 (open gate) o vuelve a 16:9 recreando la
     * sesion. Sin avisar onReady: eso restauraria los ajustes de arranque
     * y desharía lo que el usuario esta tocando.
     */
    public void setPreview4x3(final boolean fourThree) {
        wantPreview43 = fourThree;
        cam.post(() -> applyPreviewSize(want720pPreview ? pickPreviewSize720()
                : fourThree ? pickPreviewSize43() : pickPreviewSize()));
    }

    /** Preview a 720p para la sesion de alta velocidad (y vuelta al terminar). */
    public void setSlowMoPreview(final boolean on) {
        want720pPreview = on;
        if (on) hsPreviewFallback = false;
        cam.post(() -> applyPreviewSize(on ? pickPreviewSize720()
                : wantPreview43 ? pickPreviewSize43() : pickPreviewSize()));
    }

    private Size pickPreviewSize720() {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return previewSize;
        Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
        if (sizes == null || sizes.length == 0) return previewSize;
        Size best = null;
        for (Size s : sizes) {
            if (s.getWidth() == 1280 && s.getHeight() == 720) return s;
            if (s.getWidth() > 1280 || s.getHeight() > 720) continue;
            if (best == null || (long) s.getWidth() * s.getHeight()
                    > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : previewSize;
    }

    /** Aplica un tamano de preview recreando la sesion, sin onReady. En hilo de camara. */
    private void applyPreviewSize(Size ns) {
        if (device == null || surfaceTexture == null || chars == null) return;
        if (ns == null || ns.equals(previewSize)) return;
        previewSize = ns;
        surfaceTexture.setDefaultBufferSize(ns.getWidth(), ns.getHeight());
        main.post(() -> {
            textureView.setPreviewSize(ns);
            // fundido breve: al cambiar el tamano del buffer salen
            // 1-2 frames estirados hasta que la vista se adapta
            textureView.animate().cancel();
            textureView.setAlpha(0.15f);
            textureView.animate().alpha(1f).setDuration(280).setStartDelay(90).start();
        });
        suppressReadyCount++;
        createSession();
    }

    /**
     * Cierra la sesion actual abortando primero si es de alta velocidad:
     * cerrar una sesion HS en plena rafaga dejaba al HAL esperando drenar
     * (timeout de 5 s y dispositivo en error).
     */
    private void closeSessionSafe() {
        if (session == null) return;
        if (session instanceof CameraConstrainedHighSpeedCaptureSession) {
            // abortar sin bloquear: stopRepeating() en una sesion HS espera
            // al HAL hasta el timeout de drenaje y deja el dispositivo en error
            try { session.abortCaptures(); } catch (Exception ignored) { }
        }
        try { session.close(); } catch (Exception ignored) { }
        session = null;
    }

    /**
     * Cierra el dispositivo entero y lo reabre para crear la sesion pedida
     * (1=preview, 2=grabacion). Cerrar una sesion HS de preview en plena
     * rafaga dejaba al HAL esperando drenar hasta el timeout y en error;
     * cerrar el dispositivo no bloquea este hilo.
     */
    private void reopenDeviceFor(int what, boolean withAudio) {
        pendingAfterReopen = what;
        pendingRecordWithAudio = withAudio;
        if (session != null) {
            try { session.abortCaptures(); } catch (Exception ignored) { }
            session = null;
        }
        if (device != null) {
            device.close();
            device = null;
        }
        opening = true;
        try {
            manager.openCamera(cameraId, deviceCallback, cam);
        } catch (SecurityException e) {
            opening = false;
            pendingAfterReopen = 0;
            fail("Sin permiso de camara para reabrirla");
        } catch (Exception e) {
            opening = false;
            pendingAfterReopen = 0;
            fail("No pude reabrir la camara: " + e.getMessage());
        }
    }

    /** Preview en sesion de alta velocidad (camara lenta): se ve a 120 fps. */
    private void createSlowMoPreviewSession() {
        try {
            List<Surface> surfaces = new ArrayList<>();
            surfaces.add(previewSurface);
            closeSessionSafe();
            device.createConstrainedHighSpeedCaptureSession(surfaces,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            opening = false;
                            Log.i(TAG, "preview alta velocidad configurado");
                            updateRepeating();
                            boolean notify = suppressReadyCount == 0;
                            if (suppressReadyCount > 0) suppressReadyCount--;
                            if (notify) main.post(() -> listener.onReady(CameraEngine.this));
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession s) {
                            Log.w(TAG, "preview alta velocidad rechazada; uso normal");
                            hsPreviewFallback = true;
                            createSession();
                        }
                    }, cam);
        } catch (Exception e) {
            Log.w(TAG, "preview alta velocidad", e);
            hsPreviewFallback = true;
            createSession();
        }
    }

    private void createSession() {
        if (previewSurface == null) {
            opening = false;
            return;
        }
        if (session instanceof CameraConstrainedHighSpeedCaptureSession
                && !want720pPreview) {
            reopenDeviceFor(1, false);
            return;
        }
        if (want720pPreview && !hsPreviewFallback) {
            createSlowMoPreviewSession();
            return;
        }
        try {
            if (jpegReader == null) {
                jpegReader = ImageReader.newInstance(jpegSize.getWidth(), jpegSize.getHeight(), ImageFormat.JPEG, 2);
                jpegReader.setOnImageAvailableListener(this::onJpeg, cam);
            }
            if (rawEnabled && rawReader == null && rawSize != null) {
                rawReader = ImageReader.newInstance(rawSize.getWidth(), rawSize.getHeight(), ImageFormat.RAW_SENSOR, 1);
                rawReader.setOnImageAvailableListener(this::onRaw, cam);
            }
            List<Surface> surfaces = new ArrayList<>();
            surfaces.add(previewSurface);
            surfaces.add(jpegReader.getSurface());
            if (rawEnabled && rawReader != null) surfaces.add(rawReader.getSurface());

            closeSessionSafe();
            device.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    opening = false;
                    updateRepeating();
                    boolean notify = suppressReadyCount == 0;
                    if (suppressReadyCount > 0) suppressReadyCount--;
                    if (notify) main.post(() -> listener.onReady(CameraEngine.this));
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession s) {
                    if (rawEnabled && !rawFailedOnce) {
                        rawFailedOnce = true;
                        rawEnabled = false;
                        if (rawReader != null) {
                            rawReader.close();
                            rawReader = null;
                        }
                        main.post(() -> listener.onStatus("RAW no soportado con preview; desactivado"));
                        createSession();
                    } else {
                        opening = false;
                        fail("No se pudo configurar la sesion");
                    }
                }
            }, cam);
        } catch (Exception e) {
            opening = false;
            fail("Sesion: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ controles

    public void apply() {
        if (pendingApply != null) cam.removeCallbacks(pendingApply);
        pendingApply = () -> {
            updateRepeating();
            main.post(() -> listener.onStatus(settingsSummary()));
        };
        cam.postDelayed(pendingApply, 40);
    }

    private void updateRepeating() {
        if (session == null || device == null || previewSurface == null) return;
        if (recording) {
            updateRecordingRequest();
            return;
        }
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(previewSurface);
            applySettings(b);
            Log.i(TAG, "AF pedido al HAL: " + afModeName(afModeFor(settings.afMode)));
            // Samsung rota el preview solo (SCALER_ROTATE_AND_CROP_AUTO) y se suma a
            // la rotacion de la vista: desactivarlo para que mande solo nuestra cuenta.
            setRotateAndCropNone(b);
            if (session instanceof CameraConstrainedHighSpeedCaptureSession) {
                try {
                    b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(120, 120));
                } catch (Exception e) {
                    Log.w(TAG, "fps 120 preview rechazado", e);
                }
                try {
                    CameraConstrainedHighSpeedCaptureSession hs =
                            (CameraConstrainedHighSpeedCaptureSession) session;
                    java.util.List<CaptureRequest> reqs = hs.createHighSpeedRequestList(b.build());
                    hs.setRepeatingBurst(reqs, new CameraCaptureSession.CaptureCallback() {
                        @Override
                        public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req,
                                                       TotalCaptureResult result) {
                            lastPreviewResult = result;
            lastFrameMs = SystemClock.uptimeMillis();
                            checkAfStuck(result);
                        }
                    }, cam);
                } catch (Exception e) {
                    Log.w(TAG, "preview alta velocidad", e);
                }
                return;
            }
            session.setRepeatingRequest(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req,
                                               TotalCaptureResult result) {
                    lastPreviewResult = result;
            lastFrameMs = SystemClock.uptimeMillis();
                    checkAfStuck(result);
                }
            }, cam);
        } catch (Exception e) {
            Log.w(TAG, "repeating", e);
        }
    }

    private void applySettings(CaptureRequest.Builder b) {
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);

        if (settings.manualAe) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampExposure(settings.exposureNs));
            b.set(CaptureRequest.SENSOR_SENSITIVITY, clampIso(settings.iso));
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampEv(settings.evSteps));
        }

        if (settings.afMode == AF_MANUAL || settings.afMode == AF_INFINITY) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE,
                    clampFocus(settings.afMode == AF_INFINITY ? 0f : settings.focusDiopters));
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, afModeFor(settings.afMode));
        }

        if (settings.manualWb) {
            if (settings.useLockedGains && settings.lockedGains != null) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                if (settings.gradingFlat) {
                    // plano tipo RAW: matriz estandar (sensor -> XYZ -> sRGB)
                    // en vez del toque de Samsung: primarios correctos sin
                    // saturacion horneada; el preset trabaja sobre eso
                    // (maxima latitud para gradar, imagen lavada de monitor)
                    b.set(CaptureRequest.COLOR_CORRECTION_MODE,
                            CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                    b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, getStandardCcm());
                } else {
                    // FAST: el HAL aplica su matriz de color completa con estas
                    // ganancias. Con TRANSFORM_MATRIX y sin matriz salia lavado.
                    b.set(CaptureRequest.COLOR_CORRECTION_MODE,
                            CameraMetadata.COLOR_CORRECTION_MODE_FAST);
                }
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, settings.lockedGains);
            } else if (hasManualPost()) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, WbUtil.gains(settings.kelvin, settings.tint));
                b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, WbUtil.IDENTITY);
            } else if (vendorWbOk) {
                // HAL de Samsung: temperatura de color real sin MANUAL_POST_PROCESSING
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                trySet(b, K_SAM_COLOR_TEMP, clampKelvin(settings.kelvin));
                trySet(b, K_SAM_WB_LEVEL, Math.round(settings.tint * 4f));
            } else {
                b.set(CaptureRequest.CONTROL_AWB_MODE, presetForKelvin(settings.kelvin));
                b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_FAST);
            }
        } else {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO);
            b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_FAST);
        }

        // curva de tono propia (solo HAL con MANUAL_POST_PROCESSING, p. ej.
        // el LEVEL_3 del A04): Suave comprime las altas luces, Plana levanta
        // las sombras; en un LIMITED como el A16 esto no se aplica
        if (hasManualPost() && settings.toneCurveMode > 0) {
            try {
                b.set(CaptureRequest.TONEMAP_MODE,
                        CameraMetadata.TONEMAP_MODE_HIGH_QUALITY);
                b.set(CaptureRequest.TONEMAP_CURVE, makeToneCurve(settings.toneCurveMode));
            } catch (Exception ignored) { }
        }

        Rect crop = cropRect();
        if (crop != null) b.set(CaptureRequest.SCALER_CROP_REGION, crop);

        if (settings.afMode == AF_CONTINUOUS) {
            // sin zona tocada se enfoca el 40% central: el AF no se va a las
            // esquinas a buscar contraste y deja de bombeando en cada toma
            MeteringRectangle[] ar = afRegions != null ? afRegions : centerRegion();
            if (ar != null) b.set(CaptureRequest.CONTROL_AF_REGIONS, ar);
        }
        if (!settings.manualAe) {
            // sin zona tocada: ponderacion central (40%) en vez de todo el
            // cuadro; con el cielo mandando en la media, el sujeto salia
            // negro a contraluz (asi mide OpenCamera de fabrica)
            MeteringRectangle[] aer = aeRegions != null ? aeRegions : centerRegion();
            if (aer != null) b.set(CaptureRequest.CONTROL_AE_REGIONS, aer);
        }

        if (hasOis()) {
            b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    settings.ois ? CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                            : CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF);
        }

        if (hasFlash()) {
            b.set(CaptureRequest.FLASH_MODE, settings.torch
                    ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);
        }

        // Samsung suaviza y sobreenfoca por defecto: apagarlo da detalle real
        if (settings.cleanImage) {
            if (nrOffOk()) b.set(CaptureRequest.NOISE_REDUCTION_MODE,
                    CameraMetadata.NOISE_REDUCTION_MODE_OFF);
            if (edgeOffOk()) b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF);
        }

        b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
        b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
    }

    public void capture() {
        cam.post(() -> {
            if (want720pPreview && !recording) {
                main.post(() -> listener.onError("Camara lenta activa: desactivala para hacer fotos"));
                return;
            }
            if (session == null || device == null || jpegReader == null) return;
            try {
                CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(jpegReader.getSurface());
                if (rawEnabled && rawReader != null) b.addTarget(rawReader.getSurface());
                applySettings(b);
                if (settings.afMode == AF_CONTINUOUS || settings.afMode == AF_SINGLE) {
                    b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
                }
                b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation());
                b.set(CaptureRequest.JPEG_QUALITY, (byte) 97);
                lastStillResult = null;
                if (pendingRaw != null) {
                    pendingRaw.close();
                    pendingRaw = null;
                }
                session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                    @Override
                    public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req,
                                                   TotalCaptureResult result) {
                        lastStillResult = result;
                        if (pendingRaw != null) {
                            Image img = pendingRaw;
                            pendingRaw = null;
                            saveRawImage(img, result);
                        }
                        main.post(() -> listener.onStatus("Guardando foto..."));
                    }
                }, cam);
            } catch (Exception e) {
                fail("Captura: " + e.getMessage());
            }
        });
    }

    public void setRawEnabled(boolean on) {
        cam.post(() -> {
            if (on && rawSize == null) {
                main.post(() -> listener.onError("Este telefono no expone RAW por Camera2"));
                return;
            }
            if (rawEnabled == on) return;
            rawEnabled = on;
            rawFailedOnce = false;
            if (rawReader != null) {
                rawReader.close();
                rawReader = null;
            }
            if (device != null) createSession();
        });
    }

    public void tapFocus(float nx, float ny) {
        if (activeArray == null) return;
        Rect crop = cropRect();
        if (crop == null) crop = activeArray;
        int x = crop.left + (int) (nx * crop.width());
        int y = crop.top + (int) (ny * crop.height());
        int half = Math.max(40, Math.min(crop.width(), crop.height()) / 12);
        int left = Math.max(crop.left, x - half);
        int top = Math.max(crop.top, y - half);
        int right = Math.min(crop.right, x + half);
        int bottom = Math.min(crop.bottom, y + half);
        MeteringRectangle mr = new MeteringRectangle(new Rect(left, top, right, bottom), 1000);
        afRegions = new MeteringRectangle[]{mr};
        // la zona de medicion es mas ancha que la de enfoque: una cara
        // pequena en un encuadre enorme apenas pesaba con la misma zona
        int aeHalf = Math.max(60, Math.min(crop.width(), crop.height()) / 6);
        Rect aeRect = new Rect(
                Math.max(crop.left, x - aeHalf),
                Math.max(crop.top, y - aeHalf),
                Math.min(crop.right, x + aeHalf),
                Math.min(crop.bottom, y + aeHalf));
        aeRegions = new MeteringRectangle[]{new MeteringRectangle(aeRect, 1000)};
        if (settings.afMode == AF_CONTINUOUS || settings.afMode == AF_SINGLE) triggerAf();
        else apply();
    }

    /** Zona de enfoque por defecto: el 40% central del encuadre actual. */
    private MeteringRectangle[] centerRegion() {
        Rect crop = cropRect();
        if (crop == null) crop = activeArray;
        if (crop == null) return null;
        int w = Math.max(1, Math.round(crop.width() * 0.40f));
        int h = Math.max(1, Math.round(crop.height() * 0.40f));
        Rect r = new Rect(crop.centerX() - w / 2, crop.centerY() - h / 2,
                crop.centerX() + w / 2, crop.centerY() + h / 2);
        return new MeteringRectangle[]{new MeteringRectangle(r, 1000)};
    }

    /**
     * AF continuo que se queda clavado: si el HAL lleva rato sin foco (escena
     * plana, poca luz o el sujeto se movio) se lanza un unico reenfoque. Sin
     * esto la toma se queda borrosa hasta que algo pasa por delante.
     */
    private void checkAfStuck(TotalCaptureResult result) {
        if (settings.afMode != AF_CONTINUOUS) { afUnfocusedSince = 0L; return; }
        Integer st = result.get(CaptureResult.CONTROL_AF_STATE);
        if (st == null) return;
        boolean bad = st == CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED
                || st == CameraMetadata.CONTROL_AF_STATE_INACTIVE;
        long now = SystemClock.uptimeMillis();
        if (!bad) { afUnfocusedSince = 0L; return; }
        if (afUnfocusedSince == 0L) { afUnfocusedSince = now; return; }
        // antes 1,5 s / 2 s: con el continuo de foto se nota muchisimo mas, asi
        // que se reintenta antes (0,8 s) sin machacar al HAL (min. 1,2 s)
        if (now - afUnfocusedSince < 800L || now - lastAfNudge < 1200L) return;
        lastAfNudge = now;
        afUnfocusedSince = now;
        Log.i(TAG, "AF-C sin foco: pulso de reenfoque");
        triggerAf();
    }

    /** Vuelve la zona de enfoque/medicion al centro. */
    public void resetFocusRegion() {
        afRegions = null;
        aeRegions = null;
        if (settings.afMode == AF_CONTINUOUS || settings.afMode == AF_SINGLE) triggerAf();
        else apply();
    }

    private void triggerAf() {
        cam.post(() -> {
            if (session == null || device == null || previewSurface == null) return;
            try {
                CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                b.addTarget(previewSurface);
                applySettings(b);
                // en CONTINUOUS_* el HAL ignora AF_TRIGGER_START. Se pide un solo
                // frame en AF_MODE_AUTO con el trigger (truco de Open Camera): eso
                // reinicia la busqueda de foco ya y el siguiente frame repetido
                // vuelve a continuo desde donde toque.
                if (settings.afMode == AF_CONTINUOUS) {
                    b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO);
                }
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
                session.capture(b.build(), null, cam);
            } catch (Exception e) {
                Log.w(TAG, "af", e);
            }
        });
    }

    // ------------------------------------------------------------------ balance de blancos Samsung

    private <T> void trySet(CaptureRequest.Builder b, CaptureRequest.Key<T> k, T v) {
        try {
            b.set(k, v);
        } catch (Exception e) {
            Log.w(TAG, "clave rechazada " + k.getName() + ": " + e.getMessage());
        }
    }

    public boolean hasVendorWb() {
        return vendorWbOk || getKelvinRange() != null;
    }

    public int[] getKelvinRange() {
        if (chars == null) return null;
        int[] r = chars.get(C_SAM_COLOR_TEMP_RANGE);
        if (r != null && r.length >= 2 && r[1] > r[0]) return r;
        return null;
    }

    public int[] getWbLevelRange() {
        if (chars == null) return null;
        int[] r = chars.get(C_SAM_WB_LEVEL_RANGE);
        if (r != null && r.length >= 2) return r;
        return null;
    }

    public int clampKelvin(int k) {
        int[] r = getKelvinRange();
        if (r == null) return Math.max(2000, Math.min(10000, k));
        return Math.max(r[0], Math.min(r[1], k));
    }

    private int presetForKelvin(int kelvin) {
        if (kelvin <= 3200) return CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT;
        if (kelvin <= 4500) return CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT;
        if (kelvin <= 5600) return CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT;
        if (kelvin <= 7000) return CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT;
        return CameraMetadata.CONTROL_AWB_MODE_SHADE;
    }

    // ------------------------------------------------------------------ sonda empirica

    /**
     * Aplica peticiones manuales una a una y lee lo que el HAL ejecuto de verdad.
     * Escribe el informe en files/probe/sonda.txt y en Logcat (tag CamFerL).
     */
    public void probe() {
        cam.post(() -> {
            if (probing) return;
            if (session == null || device == null) {
                main.post(() -> listener.onError("Sonda: camara no lista"));
                return;
            }
            probing = true;
            probeOut.setLength(0);
            p("SONDA camara " + cameraId + " · " + getLevelName());
            p("capacidades: " + capabilitiesText());
            p("AE modos: " + aeModesText());
            p("AWB modos: " + awbModesText());
            p("rango Kelvin Samsung: " + intsText(getKelvinRange()));
            p("rango tinte Samsung: " + intsText(getWbLevelRange()));
            main.post(() -> listener.onStatus("Sonda 1/7: linea base"));
            probeStep(0);
        });
    }

    private void probeStep(int step) {
        if (!probing) return;
        if (step > 11) {
            finishProbe();
            return;
        }
        final String label = probeLabel(step);
        probeTag = label;
        main.post(() -> listener.onStatus("Sonda " + (step + 1) + "/7: " + label));
        try {
            // el preview sigue en automatico: el ajuste manual va solo en la foto
            session.capture(probeBuilder(step, true).build(),
                    new CameraCaptureSession.CaptureCallback() {
                        @Override
                        public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req,
                                                       TotalCaptureResult result) {
                            lastPreviewResult = result;
            lastFrameMs = SystemClock.uptimeMillis();
                            readBack(label);
                        }
                    }, cam);
        } catch (Exception e) {
            p("paso " + step + " no se pudo disparar: " + e);
        }
        cam.postDelayed(() -> probeStep(step + 1), 1600);
    }

    private String probeLabel(int step) {
        switch (step) {
            case 0: return "00_auto";
            case 1: return "01_ae_manual_100ms_iso3200";
            case 2: return "02_ae_manual_1_8000_iso100";
            case 3: return "03_wb_2800K";
            case 4: return "04_wb_9000K";
            case 5: return "05_foco_infinito";
            case 6: return "06_foco_macro";
            case 7: return "07_ganancias_calido";
            case 8: return "08_ganancias_frio";
            case 9: return "09_awb_incandescente";
            case 10: return "10_awb_luz_dia";
            case 11: return "11_exp_1s";
            default: return "??";
        }
    }

    private CaptureRequest.Builder probeBuilder(int step, boolean still) throws Exception {
        CaptureRequest.Builder b = device.createCaptureRequest(
                still ? CameraDevice.TEMPLATE_STILL_CAPTURE : CameraDevice.TEMPLATE_PREVIEW);
        if (still) {
            b.addTarget(jpegReader.getSurface());
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation());
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
        } else {
            b.addTarget(previewSurface);
        }
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 0);
        b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO);
        b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
        b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);

        switch (step) {
            case 1:
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, 100_000_000L);
                b.set(CaptureRequest.SENSOR_SENSITIVITY, 3200);
                break;
            case 2:
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, 125_000L);
                b.set(CaptureRequest.SENSOR_SENSITIVITY, 100);
                break;
            case 3:
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                trySet(b, K_SAM_COLOR_TEMP, 2800);
                trySet(b, K_SAM_WB_LEVEL, 0);
                break;
            case 4:
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                trySet(b, K_SAM_COLOR_TEMP, 9000);
                break;
            case 5:
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, 0f);
                break;
            case 6:
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, 10f);
                break;
            case 7:
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                b.set(CaptureRequest.COLOR_CORRECTION_MODE,
                        CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, new RggbChannelVector(2.0f, 1.0f, 1.0f, 0.5f));
                break;
            case 8:
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF);
                b.set(CaptureRequest.COLOR_CORRECTION_MODE,
                        CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, new RggbChannelVector(0.5f, 1.0f, 1.0f, 2.0f));
                break;
            case 9:
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT);
                break;
            case 10:
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT);
                break;
            case 11:
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, 1_000_000_000L);
                b.set(CaptureRequest.SENSOR_SENSITIVITY, 800);
                break;
            default:
                break;
        }
        return b;
    }

    private void shootProbe(int step) {
        try {
            session.capture(probeBuilder(step, true).build(), null, cam);
        } catch (Exception e) {
            p("foto sonda " + step + " fallo: " + e);
        }
    }

    private void readBack(String label) {
        TotalCaptureResult r = lastPreviewResult;
        if (r == null) {
            p(label + ": sin resultado de captura");
            return;
        }
        Long exp = r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        Integer iso = r.get(CaptureResult.SENSOR_SENSITIVITY);
        RggbChannelVector g = r.get(CaptureResult.COLOR_CORRECTION_GAINS);
        Integer awbMode = r.get(CaptureResult.CONTROL_AWB_MODE);
        Integer awbState = r.get(CaptureResult.CONTROL_AWB_STATE);
        Float focus = r.get(CaptureResult.LENS_FOCUS_DISTANCE);
        Integer temp = null, wbLevel = null;
        try {
            temp = r.get(R_SAM_COLOR_TEMP);
            wbLevel = r.get(R_SAM_WB_LEVEL);
        } catch (Exception ignored) { }
        p(String.format(Locale.US,
                "%s -> exp=%s iso=%s ganancias=%s awb=%s/%s focoDiop=%s tempSam=%s tinteSam=%s",
                label, exp == null ? "-" : exp + "ns", iso, gainsText(g), awbMode, awbState,
                focus, temp, wbLevel));
        if (label.startsWith("11")) probeLongExp = exp;
    }

    private boolean stepHasWb(String label) {
        return label.contains("wb_");
    }

    private void finishProbe() {
        probing = false;
        probeTag = null;

        p("");
        p("=== CONCLUSIONES ===");
        boolean aeOk = false;
        if (stAeLong != null && stAeFast != null) {
            double l1 = stAeLong[3], l2 = stAeFast[3];
            aeOk = Math.abs(l1 - l2) > 25;
            p(String.format(Locale.US,
                    "AE manual: luma %.0f (200ms ISO3200) vs %.0f (1/8000 ISO100) -> %s",
                    l1, l2, aeOk ? "OBEDECE" : "IGNORADO por el HAL"));
        } else {
            p("AE manual: sin fotos de comparacion");
        }

        boolean wbOk = false;
        if (stWb2800 != null && stWb9000 != null) {
            double dr = stWb2800[0] - stWb9000[0];
            double db = stWb2800[2] - stWb9000[2];
            wbOk = Math.abs(dr) >= 3 || Math.abs(db) >= 3;
            p(String.format(Locale.US,
                    "WB Kelvin: 2800K R=%.0f B=%.0f | 9000K R=%.0f B=%.0f (dR=%.0f dB=%.0f) -> %s",
                    stWb2800[0], stWb2800[2], stWb9000[0], stWb9000[2], dr, db,
                    wbOk ? "OBEDECE" : "IGNORADO por el HAL"));
        } else {
            p("WB Kelvin: sin fotos de comparacion");
        }

        boolean focusOk = false;
        if (stFocusInf != null && stFocusMacro != null) {
            double d1 = stFocusInf[4], d2 = stFocusMacro[4];
            focusOk = Math.abs(d1 - d2) > 0.05 * Math.max(1, Math.max(d1, d2));
            p(String.format(Locale.US, "Foco manual: detalle inf=%.2f macro=%.2f -> %s",
                    d1, d2, focusOk ? "OBEDECE" : "IGNORADO (o escena sin textura)"));
        }

        boolean gainsOk = false;
        if (stWarm != null && stCool != null) {
            double dr = stWarm[0] - stCool[0];
            double db = stWarm[2] - stCool[2];
            gainsOk = Math.abs(dr) >= 3 || Math.abs(db) >= 3;
            p(String.format(Locale.US,
                    "Ganancias manuales: calido R=%.0f B=%.0f | frio R=%.0f B=%.0f (dR=%.0f dB=%.0f) -> %s",
                    stWarm[0], stWarm[2], stCool[0], stCool[2], dr, db,
                    gainsOk ? "OBEDECE" : "IGNORADO por el HAL"));
        }

        boolean presetOk = false;
        if (stInc != null && stDay != null) {
            double dr = stInc[0] - stDay[0];
            double db = stInc[2] - stDay[2];
            presetOk = Math.abs(dr) >= 3 || Math.abs(db) >= 3;
            p(String.format(Locale.US,
                    "Presets AWB: incandescente R=%.0f B=%.0f | luz dia R=%.0f B=%.0f -> %s",
                    stInc[0], stInc[2], stDay[0], stDay[2],
                    presetOk ? "OBEDECE" : "IGNORADO"));
        }

        boolean longOk = probeLongExp != null && probeLongExp > 200_000_000L;
        p("Exposicion larga pedida 1s -> HAL aplico "
                + (probeLongExp == null ? "?" : probeLongExp + "ns") + " -> "
                + (longOk ? "SI" : "NO (limitada a "
                + (getExposureRange() == null ? "?" : getExposureRange().getUpper() + "ns") + ")"));

        vendorWbOk = wbOk;
        gainsWbOk = gainsOk;
        p("RESUMEN: kelvinSamsung=" + (wbOk ? "SI" : "NO")
                + " gananciasWB=" + (gainsOk ? "SI" : "NO")
                + " presetsAWB=" + (presetOk ? "SI" : "NO")
                + " aeManual=" + (aeOk ? "SI" : "NO")
                + " focoManual=" + (focusOk ? "SI" : "NO")
                + " expLarga=" + (longOk ? "SI" : "NO"));

        final String text = probeOut.toString();
        Log.i(TAG, "=== SONDA ===\n" + text);
        try {
            File dir = activity.getExternalFilesDir("probe");
            if (dir != null) {
                dir.mkdirs();
                File f = new File(dir, "sonda.txt");
                try (FileWriter w = new FileWriter(f, false)) {
                    w.write(text);
                }
                Log.i(TAG, "informe: " + f.getAbsolutePath());
            }
        } catch (Exception e) {
            Log.w(TAG, "no pude escribir la sonda", e);
        }
        try {
            updateRepeating();
        } catch (Exception ignored) { }
        main.post(() -> listener.onStatus("Sonda terminada (ver LOG)"));
        main.post(() -> listener.onProbe(text));
    }

    private void p(String line) {
        synchronized (probeOut) {
            probeOut.append(line).append('\n');
        }
        Log.i(TAG, line);
    }

    private String gainsText(RggbChannelVector g) {
        if (g == null) return "-";
        return String.format(Locale.US, "R%.2f G%.2f B%.2f", g.getRed(), g.getGreenEven(), g.getBlue());
    }

    private String intsText(int[] a) {
        if (a == null) return "no";
        StringBuilder sb = new StringBuilder();
        for (int v : a) {
            if (sb.length() > 0) sb.append("..");
            sb.append(v);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ video

    public boolean isRecording() {
        return recording;
    }

    // ------------------------------------------------------------------ zoom / video

    /** Ancho de detalle real (px del sensor) a 1x. */
    public int getSensorWidth() {
        return activeArray == null ? 0 : activeArray.width();
    }

    /** Pixeles reales que quedan al hacer zoom (el resto es ampliacion). */
    public int detailWidthAt(float zoom) {
        int w = getSensorWidth();
        if (w <= 0) return 0;
        return Math.round(w / Math.max(1f, zoom));
    }

    /** true si a ese zoom ya no queda detalle suficiente para 1080p real. */
    public boolean losesDetailAt(float zoom) {
        return detailWidthAt(zoom) < 1920;
    }

    /** Zoom suave (para una toma con zoom): interpola el recorte durante ms. */
    public void zoomTo(final float target, final int ms) {
        final float from = settings.zoom;
        final float to = Math.max(1f, Math.min(getMaxZoom(), target));
        if (ms <= 0) {
            settings.zoom = to;
            apply();
            return;
        }
        final long t0 = SystemClock.uptimeMillis();
        Runnable step = new Runnable() {
            @Override
            public void run() {
                long dt = SystemClock.uptimeMillis() - t0;
                float k = Math.min(1f, dt / (float) ms);
                float e = k * k * (3 - 2 * k); // suavizado
                settings.zoom = from + (to - from) * e;
                apply();
                if (k < 1f) cam.postDelayed(this, 33);
            }
        };
        cam.post(step);
    }

    /** Fija exposicion e ISO a los valores que el HAL esta usando ahora. */
    public boolean lockExposure() {
        TotalCaptureResult r = lastPreviewResult;
        if (r == null) return false;
        Long exp = r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        Integer iso = r.get(CaptureResult.SENSOR_SENSITIVITY);
        if (exp == null || iso == null) return false;
        settings.exposureNs = exp;
        settings.iso = iso;
        settings.manualAe = true;
        apply();
        return true;
    }

    /** Fija el balance de blancos a las ganancias que el HAL aplica ahora. */
    public boolean lockWhiteBalance() {
        TotalCaptureResult r = lastPreviewResult;
        if (r == null) return false;
        RggbChannelVector g = r.get(CaptureResult.COLOR_CORRECTION_GAINS);
        if (g == null) return false;
        settings.lockedGains = g;
        settings.useLockedGains = true;
        settings.manualWb = true;
        // si el HAL dice a que temperatura esta midiendo, el HUD y el slider
        // ensenan ese valor en vez del ultimo que se toco a mano
        Integer k = r.get(R_SAM_COLOR_TEMP);
        if (k != null && k > 0) settings.kelvin = k;
        apply();
        return true;
    }

    /** Kelvin que reporta el HAL de Samsung; 0 si no lo expone. */
    public int currentKelvin() {
        TotalCaptureResult r = lastPreviewResult;
        if (r == null) return 0;
        Integer k = null;
        try { k = r.get(R_SAM_COLOR_TEMP); } catch (Exception ignored) { }
        return k == null ? 0 : k;
    }

    /** Ganancias de WB que el HAL esta aplicando ahora mismo (null si aun no mide). */
    public RggbChannelVector currentGains() {
        TotalCaptureResult r = lastPreviewResult;
        return r == null ? null : r.get(CaptureResult.COLOR_CORRECTION_GAINS);
    }

    /** Fija el WB a unas ganancias concretas (cuentagotas). */
    public void lockWhiteBalanceTo(RggbChannelVector g) {
        if (g == null) return;
        settings.lockedGains = g;
        settings.useLockedGains = true;
        settings.manualWb = true;
        apply();
    }

    public void unlockExposure() {
        settings.manualAe = false;
        apply();
    }

    public void unlockWhiteBalance() {
        settings.manualWb = false;
        settings.useLockedGains = false;
        apply();
    }

    public long getExposureNow() {
        TotalCaptureResult r = lastPreviewResult;
        Long e = r == null ? null : r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        return e == null ? 0 : e;
    }

    public int getIsoNow() {
        TotalCaptureResult r = lastPreviewResult;
        Integer i = r == null ? null : r.get(CaptureResult.SENSOR_SENSITIVITY);
        return i == null ? 0 : i;
    }

    /** Fija la obturación a la regla de 180 grados (1 / 2·fps) con el ISO actual. */
    public void shutter180() {
        int iso = getIsoNow();
        if (iso <= 0) iso = settings.iso;
        settings.iso = clampIso(iso);
        settings.exposureNs = clampExposure(1_000_000_000L / (2L * Math.max(1, settings.videoFps)));
        settings.manualAe = true;
        apply();
    }

    /** Nivel de audio actual (0-32767) mientras se graba. */
    public int getAudioLevel() {
        try {
            return recorder == null ? 0 : recorder.getMaxAmplitude();
        } catch (Exception e) {
            return 0;
        }
    }

    public long recordingMs() {
        return recording ? SystemClock.uptimeMillis() - recStartMs : 0;
    }

    public void setAudioGranted(boolean granted) {
        audioGranted = granted;
    }

    public boolean hasGyro() {
        return gyro != null && gyro.available();
    }

    public String getGyroName() {
        return gyro == null ? "-" : gyro.sensorName() + " · " + gyro.maxHz() + " Hz";
    }

    public Size getVideoSize() {
        if (videoSize == null) videoSize = pickVideoSize(false);
        return videoSize;
    }

    public void setVideoSize(Size s) {
        if (s != null) videoSize = s;
    }

    public Size pickVideoSize(boolean max) {
        return pickVideoSize(max, settings.videoFps);
    }

    private int nrOffState = 0, edgeOffState = 0; // 0 = sin comprobar

    private boolean nrOffOk() {
        if (nrOffState == 0) {
            nrOffState = supportsModeOff(
                    CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ? 1 : 2;
        }
        return nrOffState == 1;
    }

    private boolean edgeOffOk() {
        if (edgeOffState == 0) {
            edgeOffState = supportsModeOff(
                    CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ? 1 : 2;
        }
        return edgeOffState == 1;
    }

    /** true si el HAL acepta apagar la reduccion de ruido (modo OFF = 0). */
    private boolean supportsModeOff(CameraCharacteristics.Key<int[]> key) {
        try {
            int[] modes = chars.get(key);
            if (modes == null) return false;
            for (int m : modes) if (m == 0) return true;
        } catch (Exception ignored) { }
        return false;
    }

    /** El tamano mayor con esa proporcion, en pixeles. */
    private Size largestOf(Size[] sizes, float ratio) {
        Size best = null;
        for (Size s : sizes) {
            if (Math.abs((float) s.getWidth() / s.getHeight() - ratio) > 0.02f) continue;
            if (best == null || (long) s.getWidth() * s.getHeight()
                    > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best;
    }

    public Size pickVideoSize(boolean max, int fps) {
        return pickVideoSize(max, fps, false);
    }

    /**
     * @param openGate true = 4:3 a todo el sensor (4080x3060): mas campo para
     *                 reencuadrar y para el recorte de la estabilizacion.
     */
    public Size pickVideoSize(boolean max, int fps, boolean openGate) {
        try {
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) return new Size(1920, 1080);
            Size[] sizes = map.getOutputSizes(MediaRecorder.class);
            if (sizes == null || sizes.length == 0) return new Size(1920, 1080);
            if (openGate) {
                // 4:3 mas grande que el HAL pueda entregar a esos fps; si
                // ninguno llega, el mas grande sin filtrar (comportamiento previo)
                List<Size> gate = new ArrayList<>();
                for (Size s : sizes) {
                    if (Math.abs((float) s.getWidth() / s.getHeight() - 4f / 3f) > 0.02f) continue;
                    if (sizeSupportsFps(s, fps)) gate.add(s);
                }
                Size og = !gate.isEmpty() ? largestOf(gate.toArray(new Size[0]), 4f / 3f)
                        : largestOf(sizes, 4f / 3f);
                if (og != null) return og;
            }
            List<Size> sixteenNine = new ArrayList<>();
            List<Size> capable = new ArrayList<>();
            for (Size s : sizes) {
                if (Math.abs((float) s.getWidth() / s.getHeight() - 16f / 9f) >= 0.02f) continue;
                sixteenNine.add(s);
                // segun lo que anuncia ESTE telefono (en el A16 a 60 fps solo
                // pasa 1080p; un gama alta con 4K60 conserva el 4K)
                if (sizeSupportsFps(s, fps)) capable.add(s);
            }
            if (sixteenNine.isEmpty()) {
                for (Size s : sizes) sixteenNine.add(s);
            }
            List<Size> pool = !capable.isEmpty() ? capable : sixteenNine;
            Size best = null;
            for (Size s : pool) {
                long px = (long) s.getWidth() * s.getHeight();
                if (max) {
                    if (best == null || px > (long) best.getWidth() * best.getHeight()) best = s;
                } else {
                    // 1080p por defecto; si no hay, el mayor por debajo de 1920 de ancho
                    boolean is1080 = s.getWidth() == 1920;
                    boolean bestIs1080 = best != null && best.getWidth() == 1920;
                    if (is1080 && !bestIs1080) best = s;
                    else if (best == null && s.getWidth() <= 1920) best = s;
                }
            }
            return best != null ? best : sixteenNine.get(0);
        } catch (Exception e) {
            return new Size(1920, 1080);
        }
    }

    /** Rotacion que hay que dar al video para que se vea derecho al reproducirlo. */
    public int videoOrientation() {
        int facing = 0;
        try {
            Integer f = chars.get(CameraCharacteristics.LENS_FACING);
            facing = f == null ? 0 : f;
        } catch (Exception ignored) { }
        if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
            return (sensorOrientation + deviceRotation) % 360;
        }
        return (sensorOrientation - deviceRotation + 360) % 360;
    }

    /** Rotacion fisica del telefono (0/90/180/270), la manda la actividad. */
    public void setDeviceRotation(int degrees) {
        deviceRotation = ((degrees % 360) + 360) % 360;
    }

    public int getDeviceRotation() {
        return deviceRotation;
    }

    public void startRecording() {
        cam.post(() -> {
            if (recording || device == null || previewSurface == null) return;
            try {
                Size vs = settings.slowMo720 ? new Size(1280, 720) : getVideoSize();
                File dir = new File(activity.getExternalFilesDir(null), "videos");
                dir.mkdirs();
                String stamp = stamp();
                videoTmp = new File(dir, "CamFerL_VID_" + stamp + ".mp4");
                boolean withAudio = settings.recordAudio && audioGranted;
                lastHadAudio = withAudio;
                // algunos HAL anuncian tamanos que su encoder no puede
                // preparar (p. ej. 4080 en un gama baja): bajar al siguiente
                // tamano que si prepare en vez de no grabar nada
                java.util.List<Size> candList = new java.util.ArrayList<>();
                candList.add(vs);
                if (!settings.slowMo720) {
                    // siguientes tamanos del HAL con aspecto parecido (de mayor
                    // a menor) antes de bajar a 1080p/720p genericos
                    try {
                        StreamConfigurationMap map = chars.get(
                                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                        Size[] all = map == null ? null
                                : map.getOutputSizes(MediaRecorder.class);
                        if (all != null) {
                            java.util.List<Size> sorted = new java.util.ArrayList<>(
                                    java.util.Arrays.asList(all));
                            sorted.sort((a, b) -> Long.compare(
                                    (long) b.getWidth() * b.getHeight(),
                                    (long) a.getWidth() * a.getHeight()));
                            float ar = (float) vs.getWidth() / vs.getHeight();
                            for (Size s : sorted) {
                                if (s.equals(vs)) continue;
                                if (Math.abs((float) s.getWidth() / s.getHeight() - ar) > 0.02f) continue;
                                if ((long) s.getWidth() * s.getHeight()
                                        >= (long) vs.getWidth() * vs.getHeight()) continue;
                                candList.add(s);
                                if (candList.size() >= 4) break;
                            }
                        }
                    } catch (Exception ignored) { }
                    candList.add(new Size(1920, 1080));
                    candList.add(new Size(1280, 720));
                }
                Size[] candidates = candList.toArray(new Size[0]);
                Exception lastError = null;
                for (Size cand : candidates) {
                    if (cand.getWidth() == 0 || cand.getHeight() == 0) continue;
                    if (cand.getWidth() != vs.getWidth() && !sizeOffered(cand)) continue;
                    try {
                        recorder = buildRecorder(videoTmp, cand, withAudio);
                        vs = cand;
                        lastError = null;
                        break;
                    } catch (Exception e) {
                        lastError = e;
                        cleanupRecorder();
                    }
                }
                if (recorder == null) {
                    throw lastError != null ? lastError : new IllegalStateException("sin tamano de video usable");
                }
                lastVideoW = vs.getWidth();
                lastVideoH = vs.getHeight();
                recorderSurface = recorder.getSurface();
                if (settings.recordGyro && gyro != null) {
                    gyroFile = new File(dir, "CamFerL_VID_" + stamp + ".gyro.csv");
                }
                createRecordSession(withAudio);
            } catch (Exception e) {
                cleanupRecorder();
                fail("Video: " + e.getMessage());
            }
        });
    }

    /**
     * HEVC si hay encoder; si el HAL lo rechaza al preparar, se repite en H.264.
     * Si el micro "plano" (UNPROCESSED) no existe en este telefono, se cae a
     * VOICE_RECOGNITION (tambien sin procesado del sistema) y luego a MIC, en
     * vez de perder la toma entera.
     */
    /** Curvas de tono propias (8 puntos por canal, extremos 0,0 y 1,1). */
    private TonemapCurve makeToneCurve(int mode) {
        float[][] pts = mode == 2
                ? new float[][]{{0f, 0f}, {0.125f, 0.16f}, {0.25f, 0.30f}, {0.375f, 0.42f},
                        {0.5f, 0.54f}, {0.75f, 0.74f}, {0.875f, 0.87f}, {1f, 1f}}
                : new float[][]{{0f, 0f}, {0.125f, 0.10f}, {0.25f, 0.21f}, {0.375f, 0.34f},
                        {0.5f, 0.47f}, {0.75f, 0.68f}, {0.875f, 0.82f}, {1f, 1f}};
        float[] flat = new float[pts.length * 2];
        for (int i = 0; i < pts.length; i++) {
            flat[i * 2] = pts[i][0];
            flat[i * 2 + 1] = pts[i][1];
        }
        return new TonemapCurve(flat, flat, flat);
    }

    /** true si el HAL lista ese tamano exacto para MediaRecorder. */
    private boolean sizeOffered(Size want) {
        try {
            StreamConfigurationMap map = chars.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) return false;
            Size[] sizes = map.getOutputSizes(MediaRecorder.class);
            if (sizes == null) return false;
            for (Size s : sizes) {
                if (s.equals(want)) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private MediaRecorder buildRecorder(File out, Size vs, boolean withAudio) throws Exception {
        boolean hevc = settings.hevc && hasHevcEncoder();
        int src = settings.audioSource;
        Exception last;
        try {
            return buildRecorder(out, vs, withAudio, hevc, src);
        } catch (Exception e) {
            last = e;
        }
        if (hevc) {
            Log.w(TAG, "HEVC rechazado, vuelvo a H.264", last);
            try {
                return buildRecorder(out, vs, withAudio, false, src);
            } catch (Exception e) {
                last = e;
            }
        }
        if (withAudio && src == MediaRecorder.AudioSource.UNPROCESSED) {
            Log.w(TAG, "micro plano rechazado, vuelvo a voz", last);
            try {
                return buildRecorder(out, vs, true, hevc,
                        MediaRecorder.AudioSource.VOICE_RECOGNITION);
            } catch (Exception e) {
                Log.w(TAG, "micro voz rechazado, vuelvo a normal", e);
                return buildRecorder(out, vs, true, hevc, MediaRecorder.AudioSource.MIC);
            }
        }
        throw last;
    }

    private boolean hasHevcEncoder() {
        try {
            for (MediaCodecInfo ci : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (!ci.isEncoder()) continue;
                for (String t : ci.getSupportedTypes()) {
                    if ("video/hevc".equalsIgnoreCase(t.trim())) return true;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    /** Bitrate que se le pide al grabador para ese tamano y fps. */
    public int videoBitrateFor(Size vs, int fps) {
        if (vs == null) return 24_000_000;
        long px = (long) vs.getWidth() * vs.getHeight();
        // a igual calidad, bits proporcionales a los pixeles: el 4:3 tiene
        // un 33% mas que el 16:9 y con el mismo bitrate salia mas blando.
        // Tope 80 Mbps: probado en el A16, a 90 el encoder no terminaba de
        // parar la grabacion (recorder.stop() colgado) y se perdia la toma.
        int bitrate = px >= 3840L * 2160L
                ? (int) Math.min(80_000_000L, Math.max(72_000_000L, px * 72L / 10L))
                : 24_000_000;
        if (fps >= 50) bitrate = Math.max(bitrate, 40_000_000);
        if (settings.bitrateMbps > 0) bitrate = settings.bitrateMbps * 1_000_000;
        return bitrate;
    }

    /** Nombre del volumen de la tarjeta SD en MediaStore, o null si no hay tarjeta. */
    public String sdVolumeName() {
        return StorageCompat.sdVolumeName(activity);
    }

    /** Bytes libres en la tarjeta SD; -1 si no hay tarjeta. */
    public long sdFreeBytes() {
        try {
            java.io.File[] dirs = activity.getExternalFilesDirs(null);
            if (sdVolumeName() == null || dirs.length < 2 || dirs[1] == null) return -1;
            return new android.os.StatFs(dirs[1].getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    /** Bytes libres en la memoria interna. */
    public long freeBytesInternal() {
        try {
            java.io.File[] dirs = activity.getExternalFilesDirs(null);
            return new android.os.StatFs(dirs[0].getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    /** Bytes libres en el destino actual (interno o SD). */
    public long freeBytesTarget() {
        boolean sd = settings.storageTarget == 1 && sdVolumeName() != null;
        return sd ? sdFreeBytes() : freeBytesInternal();
    }

    /** Tamano que va ocupando el clip que se esta grabando (temporal interno). */
    public long tempSize() {
        File t = videoTmp;
        return t == null ? 0 : t.length();
    }

    /** Cierra la cadena: renombra las partes a ..._parte1deN.mp4, _parte2deN.mp4... */
    public void endChainParts() {
        final java.util.List<Uri> parts = new java.util.ArrayList<>(chainUris);
        final String base = chainBase;
        chainUris.clear();
        chainBase = "";
        chainPart = 0;
        if (parts.isEmpty() || base.isEmpty()) return;
        final int n = parts.size();
        io.execute(() -> {
            for (int i = 0; i < n; i++) {
                String nn = (n == 1 ? base + ".mp4"
                        : base + "_parte" + (i + 1) + "de" + n + ".mp4");
                try {
                    Uri pu = parts.get(i);
                    if (StorageCompat.legacy() || (pu.getScheme() != null
                            && "file".equals(pu.getScheme()))) {
                        File old = new File(pu.getPath());
                        File nf = new File(old.getParentFile(), nn);
                        if (old.renameTo(nf)) StorageCompat.scan(activity, nf);
                    } else {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, nn);
                        activity.getContentResolver().update(pu, cv, null, null);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "renombrar parte " + (i + 1), e);
                }
            }
            Log.i(TAG, "cadena de " + n + " partes renombrada");
        });
    }

    private MediaRecorder buildRecorder(File out, Size vs, boolean withAudio, boolean hevc,
                                        int audioSource) throws Exception {
        MediaRecorder r = new MediaRecorder();
        try {
            if (withAudio) r.setAudioSource(audioSource);
            if (withAudio && settings.audioDeviceId >= 0 && Build.VERSION.SDK_INT >= 31) {
                // micro elegido a mano en el menu (p.ej. uno USB-C conectado)
                android.media.AudioDeviceInfo dev = AudioInputs.findById(activity, settings.audioDeviceId);
                if (dev != null) {
                    try {
                        if (!r.setPreferredDevice(dev)) Log.w(TAG, "micro preferido rechazado");
                    } catch (Exception e) {
                        Log.w(TAG, "micro preferido", e);
                    }
                }
            }
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            int recFps = settings.slowMo720 ? 120 : settings.videoFps;
            r.setVideoEncodingBitRate(videoBitrateFor(vs, recFps));
            r.setVideoFrameRate(recFps);
            r.setVideoSize(vs.getWidth(), vs.getHeight());
            r.setVideoEncoder(hevc ? MediaRecorder.VideoEncoder.HEVC
                    : MediaRecorder.VideoEncoder.H264);
            if (withAudio) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                int br = settings.audioBitrate;
                if (br < 64_000 || br > 320_000) br = 128_000;
                r.setAudioEncodingBitRate(br);
                r.setAudioSamplingRate(48_000);
                r.setAudioChannels(2);
            }
            r.setOrientationHint(videoOrientation());
            r.setOutputFile(out.getAbsolutePath());
            r.prepare();
            return r;
        } catch (Exception e) {
            // un MediaRecorder a medio preparar retiene el micro y el encoder:
            // se suelta antes de reintentar o de avisar del error
            try { r.reset(); } catch (Exception ignored) { }
            try { r.release(); } catch (Exception ignored) { }
            throw e;
        }
    }

    private final CameraCaptureSession.StateCallback recordCallback =
            new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    try {
                        recorder.start();
                    } catch (Exception e) {
                        cleanupRecorder();
                        fail("No pude empezar a grabar: " + e.getMessage());
                        return;
                    }
                    recording = true;
                    recStartMs = SystemClock.uptimeMillis();
                    if (settings.recordGyro && gyro != null && gyroFile != null) {
                        // rotacion en el momento de grabar: al parar se
                        // desbloquea el giro y ya puede ser otra
                        gyroDisplayRot = activity.getWindowManager().getDefaultDisplay()
                                .getRotation();
                        gyro.start(gyroFile);
                    }
                    updateRecordingRequest();
                    main.post(() -> listener.onRecording(true, lastVideoW, lastVideoH,
                            gyro == null ? 0 : gyro.samples()));
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession s) {
                    cleanupRecorder();
                    if (settings.slowMo720) {
                        settings.slowMo720 = false;
                        setSlowMoPreview(false);
                        fail("Camara lenta 720p120 rechazada por este telefono; modo normal");
                    } else {
                        fail("No pude configurar la sesion de video");
                    }
                }
            };

    private void createRecordSession(boolean withAudio) {
        try {
            if (settings.slowMo720
                    && session instanceof CameraConstrainedHighSpeedCaptureSession) {
                // venimos del preview HS: cerrarla aqui bloquea el drenaje;
                // se reabre el dispositivo directo en sesion de grabacion
                reopenDeviceFor(2, withAudio);
                return;
            }
            List<Surface> surfaces = new ArrayList<>();
            surfaces.add(previewSurface);
            surfaces.add(recorderSurface);
            closeSessionSafe();
            if (settings.slowMo720) {
                device.createConstrainedHighSpeedCaptureSession(surfaces, recordCallback, cam);
            } else {
                device.createCaptureSession(surfaces, recordCallback, cam);
            }
        } catch (Exception e) {
            cleanupRecorder();
            if (settings.slowMo720) {
                settings.slowMo720 = false;
                setSlowMoPreview(false);
            }
            fail("Sesion de video: " + e.getMessage());
        }
    }

    private void updateRecordingRequest() {
        if (session == null || device == null || recorderSurface == null) return;
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(previewSurface);
            b.addTarget(recorderSurface);
            applySettings(b);
            setRotateAndCropNone(b);
            if (settings.slowMo720
                    && session instanceof CameraConstrainedHighSpeedCaptureSession) {
                // camara lenta: sesion de alta velocidad a 120 fps clavados.
                // El archivo sale a 120 fps (se interpreta al 25% en el editor).
                try {
                    b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(120, 120));
                } catch (Exception e) {
                    Log.w(TAG, "fps 120 rechazado", e);
                }
                try {
                    CameraConstrainedHighSpeedCaptureSession hs =
                            (CameraConstrainedHighSpeedCaptureSession) session;
                    List<CaptureRequest> reqs = hs.createHighSpeedRequestList(b.build());
                    hs.setRepeatingBurst(reqs, new CameraCaptureSession.CaptureCallback() {
                        @Override
                        public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req,
                                                       TotalCaptureResult result) {
                            lastPreviewResult = result;
            lastFrameMs = SystemClock.uptimeMillis();
                        }
                    }, cam);
                } catch (Exception e) {
                    Log.w(TAG, "peticion de alta velocidad", e);
                }
                return;
            }
            // rango fijo: sin esto el AE elegia 8-30 y el video no iba a 30 clavados
            Range<Integer> fr = fixedFpsRange(settings.videoFps);
            if (fr != null) {
                try {
                    b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fr);
                } catch (Exception e) {
                    Log.w(TAG, "rango fps rechazado " + fr, e);
                }
            }
            if (hasEis()) {
                b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        settings.eis ? CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                                : CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
            }
            session.setRepeatingRequest(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req,
                                               TotalCaptureResult result) {
                    lastPreviewResult = result;
            lastFrameMs = SystemClock.uptimeMillis();
                }
            }, cam);
        } catch (Exception e) {
            Log.w(TAG, "repeating video", e);
        }
    }

    public void stopRecording() {
        cam.post(() -> {
            if (!recording && recorder == null) return;
            recording = false;
            boolean ok = true;
            if (settings.slowMo720) {
                // en alta velocidad, parar primero el grabador: parar la
                // sesion antes dejaba al HAL esperando drenar sin salida
                try {
                    if (recorder != null) recorder.stop();
                } catch (RuntimeException e) {
                    ok = false;
                    Log.w(TAG, "recorder.stop lenta", e);
                }
                try {
                    if (session != null) session.stopRepeating();
                } catch (Exception ignored) { }
            } else {
                try {
                    if (session != null) session.stopRepeating();
                } catch (Exception ignored) { }
                try {
                    if (recorder != null) recorder.stop();
                } catch (RuntimeException e) {
                    ok = false; // grabacion demasiado corta o sin frames
                    Log.w(TAG, "recorder.stop", e);
                }
            }
            int samples = 0;
            if (gyro != null) {
                gyro.stop();
                samples = (int) gyro.samples();
            }
            lastGyroOrientation = gyroOrientation();
            gyroDisplayRot = -1;
            gyroSamples = samples;
            final File finished = videoTmp;
            final int totalSamples = samples;
            final boolean valid = ok;
            cleanupRecorder();
            main.post(() -> listener.onRecording(false, lastVideoW, lastVideoH, totalSamples));
            io.execute(() -> finishVideo(finished, valid, totalSamples));
            if (!stopping) {
                cam.postDelayed(this::createSession, 60);
            }
        });
    }

    private void cleanupRecorder() {
        try {
            if (recorder != null) {
                recorder.reset();
                recorder.release();
            }
        } catch (Exception ignored) { }
        recorder = null;
        if (recorderSurface != null) {
            recorderSurface.release();
            recorderSurface = null;
        }
    }

    /** Copia el video y los datos del giroscopio a las carpetas publicas. */
    private void finishVideo(File tmp, boolean valid, int samples) {
        if (tmp == null || !tmp.exists() || tmp.length() == 0 || !valid) {
            if (tmp != null) tmp.delete();
            main.post(() -> listener.onError("Video descartado (demasiado corto)"));
            return;
        }
        // ganancia de audio: MediaRecorder no la tiene, asi que se aplica aqui
        // reencodando solo el AAC; el video se copia tal cual
        if (lastHadAudio && settings.audioGainDb != 0) {
            boolean ok = AudioGain.apply(tmp, settings.audioGainDb);
            String g = (settings.audioGainDb > 0 ? "+" : "") + settings.audioGainDb + " dB";
            Log.i(TAG, ok ? ("audio " + g + " en " + tmp.getName())
                    : ("no pude ajustar el audio de " + tmp.getName()));
        }
        // nombre explicito: resolucion real del archivo y fps, no la fecha
        String baseName = videoFileName(tmp);
        String fileName = chainPart > 0
                ? baseName.replace(".mp4", "_parte" + chainPart + ".mp4") : baseName;
        if (chainPart > 0 && chainBase.isEmpty()) chainBase = baseName.replace(".mp4", "");
        File renamed = new File(tmp.getParentFile(), fileName);
        if (renamed.exists() || !tmp.renameTo(renamed)) {
            Log.w(TAG, "no pude renombrar " + tmp.getName());
            renamed = tmp;
        }
        tmp = renamed;
        String name = tmp.getName();
        lastVideoName = name;
        final long fileSize = tmp.length();
        Uri uri = null;
        boolean toSd = false;
        try {
            if (StorageCompat.legacy()) {
                // Android 8/9: escritura directa a la carpeta publica + MediaScanner
                boolean wantSd = settings.storageTarget == 1 && sdVolumeName() != null;
                File dir = StorageCompat.videoDirLegacy(activity, wantSd);
                try {
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new java.io.IOException("no puedo crear " + dir);
                    }
                    File dst = new File(dir, name);
                    copyFileTo(tmp, dst);
                    toSd = wantSd && StorageCompat.isSdLegacy(activity, dir);
                    uri = Uri.fromFile(dst);
                    StorageCompat.scan(activity, dst);
                } catch (Exception e) {
                    // sin permiso de escritura: se guarda en la carpeta propia de la app
                    Log.w(TAG, "guardar video publico", e);
                    dir = new File(activity.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CamFerL");
                    if (dir != null) {
                        dir.mkdirs();
                        File dst = new File(dir, name);
                        copyFileTo(tmp, dst);
                        toSd = false;
                        uri = Uri.fromFile(dst);
                    }
                }
                lastSavedToSd = toSd;
                if (chainPart > 0 && uri != null) chainUris.add(uri);
            } else {
                // si esta pedida la tarjeta SD y hay tarjeta, se guarda ahi; si no, a la interna
                String sdVol = settings.storageTarget == 1 ? sdVolumeName() : null;
                toSd = sdVol != null;
                String vol = toSd ? sdVol : MediaStore.VOLUME_EXTERNAL_PRIMARY;
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/CamFerL");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = activity.getContentResolver().insert(
                        MediaStore.Video.Media.getContentUri(vol), v);
                if (uri == null && toSd) {
                    Log.w(TAG, "la SD rechazo el video, vuelvo a la memoria interna");
                    toSd = false;
                    uri = activity.getContentResolver().insert(
                            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
                }
                lastSavedToSd = toSd;
                if (chainPart > 0 && uri != null) chainUris.add(uri);
                if (uri != null) {
                    try (OutputStream os = activity.getContentResolver().openOutputStream(uri);
                         java.io.FileInputStream in = new java.io.FileInputStream(tmp)) {
                        if (os != null) {
                            byte[] buf = new byte[1 << 16];
                            int n;
                            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        }
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    activity.getContentResolver().update(uri, done, null, null);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "guardar video", e);
        }
        if (uri != null) tmp.delete();

        // metadatos para Gyroflow + csv del giroscopio a Descargas/CamFerL
        copyGyroToPublic(name, samples);
        if (uri == null && !tmp.exists()) {
            main.post(() -> listener.onError("No pude guardar el video"));
            return;
        }
        main.post(() -> listener.onVideoSaved(name, fileSize, samples));
    }

    private void copyGyroToPublic(String videoName, int samples) {
        try {
            String base = videoName.replace(".mp4", "");
            String json = gyroMetadataJson(videoName, samples);
            File dir = new File(activity.getExternalFilesDir(null), "videos");
            File jsonFile = new File(dir, base + ".gyro.json");
            try (FileWriter w = new FileWriter(jsonFile, false)) {
                w.write(json);
            }
            putDownload(base + ".gyro.json", "application/json", json.getBytes("UTF-8"));
            if (gyroFile != null && gyroFile.exists()) {
                java.io.FileInputStream in = new java.io.FileInputStream(gyroFile);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                putDownload(base + ".gyro.csv", "text/csv", bos.toByteArray());
                // .gcsv en formato Gyroflow: sidecar con el mismo nombre que el video
                // para que se cargue solo al abrir el mp4
                byte[] gcsv = gyroGcsv(videoName, gyroFile,
                lastGyroOrientation.isEmpty() ? gyroOrientation() : lastGyroOrientation);
                if (gcsv != null) {
                    // Android no deja archivos que no son video en Movies, asi que el
                    // sidecar va a Descargas junto al csv; y el mime tiene que ser
                    // generico para que no le pegue ".csv" al nombre.
                    putDownload(base + ".gcsv", "application/octet-stream", gcsv);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "copiar giroscopio", e);
        }
    }

    /**
     * Orientacion del IMU respecto a los ejes de la imagen (sintaxis de Gyroflow:
     * mayuscula = eje positivo, minuscula = negado; orden camX, camY, camZ).
     * Imagen: X derecha, Y ABAJO, Z hacia dentro de la escena. Sensor Android:
     * X derecha, Y arriba, Z hacia el usuario (la camara trasera mira a -Z).
     * Antes un signo iba invertido en cada rotacion y Gyroflow estabilizaba
     * al reves en un eje; estas son rotaciones propias (det = +1).
     */
    private String gyroOrientation() {
        int rot = gyroDisplayRot >= 0 ? gyroDisplayRot
                : activity.getWindowManager().getDefaultDisplay().getRotation();
        switch (rot) {
            case Surface.ROTATION_90: return "yxz";
            case Surface.ROTATION_180: return "xYz";
            case Surface.ROTATION_270: return "YXz";
            default: return "Xyz";
        }
    }

    /** Convierte el csv simple (t,gx,gy,gz) al .gcsv que entiende Gyroflow. */
    private byte[] gyroGcsv(String videoName, File csv, String orientation) {
        if (csv == null || !csv.exists()) return null;
        try {
            StringBuilder sb = new StringBuilder(1 << 16);
            sb.append("GYROFLOW IMU LOG\n")
                    .append("version,1.3\n")
                    .append("id,CamFerL_samsung_a16\n")
                    .append("orientation,").append(orientation).append('\n')
                    .append("note,giroscopio del telefono\n")
                    .append("fwversion,CamFerL\n")
                    .append("vendor,camferl\n")
                    .append("videofilename,").append(videoName).append('\n')
                    .append("tscale,1.0\n")   // la t ya va en segundos
                    .append("gscale,1.0\n")   // el gyro ya va en rad/s
                    .append("t,gx,gy,gz\n");
            try (BufferedReader r = new BufferedReader(new FileReader(csv), 1 << 16)) {
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    sb.append(line).append('\n');
                }
            }
            return sb.toString().getBytes("UTF-8");
        } catch (Exception e) {
            Log.w(TAG, "generar gcsv", e);
            return null;
        }
    }

    private void copyFileTo(File src, File dst) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(src);
             OutputStream os = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
    }

    private OutputStream openOut(Uri uri) throws Exception {
        if (uri.getScheme() != null && "file".equals(uri.getScheme())) {
            return new FileOutputStream(new File(uri.getPath()));
        }
        return activity.getContentResolver().openOutputStream(uri);
    }

    private void putDownload(String name, String mime, byte[] data) {
        try {
            if (StorageCompat.legacy()) {
                boolean wantSd = settings.storageTarget == 1 && sdVolumeName() != null;
                File dir = StorageCompat.downloadDirLegacy(activity, wantSd);
                try {
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new java.io.IOException("no puedo crear " + dir);
                    }
                    File f = new File(dir, name);
                    try (OutputStream os = new java.io.FileOutputStream(f)) {
                        os.write(data);
                    }
                    StorageCompat.scan(activity, f);
                } catch (Exception e) {
                    Log.w(TAG, "descarga publica " + name, e);
                    File alt = new File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "CamFerL");
                    if (alt != null) {
                        alt.mkdirs();
                        File f = new File(alt, name);
                        try (OutputStream os = new java.io.FileOutputStream(f)) {
                            os.write(data);
                        }
                    }
                }
                return;
            }
            // sidecar del giro: a la misma tarjeta donde fue el video, si hay
            String vol = MediaStore.VOLUME_EXTERNAL_PRIMARY;
            if (settings.storageTarget == 1) {
                String sd = sdVolumeName();
                if (sd != null) vol = sd;
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/CamFerL");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = activity.getContentResolver().insert(
                    MediaStore.Downloads.getContentUri(vol), v);
            if (uri == null && !MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(vol)) {
                uri = activity.getContentResolver().insert(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            }
            if (uri == null) return;
            try (OutputStream os = activity.getContentResolver().openOutputStream(uri)) {
                if (os != null) os.write(data);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            activity.getContentResolver().update(uri, done, null, null);
        } catch (Exception e) {
            Log.w(TAG, "descarga " + name, e);
        }
    }

    private String gyroMetadataJson(String videoName, int samples) {
        float focalMm = 0f;
        float sensorW = 0f, sensorH = 0f;
        try {
            float[] fl = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            if (fl != null && fl.length > 0) focalMm = fl[0];
            android.util.SizeF sz = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (sz != null) {
                sensorW = sz.getWidth();
                sensorH = sz.getHeight();
            }
        } catch (Exception ignored) { }
        double focalPx = 0;
        if (sensorW > 0 && focalMm > 0) {
            double cropW = activeArray == null ? sensorW
                    : sensorW * (lastVideoW / (double) Math.max(1, activeArray.width()));
            focalPx = lastVideoW * focalMm / Math.max(0.0001, cropW);
        }
        int display = activity.getWindowManager().getDefaultDisplay().getRotation() * 90;
        return String.format(Locale.US,
                "{\n" +
                        "  \"app\": \"CamFerL\",\n" +
                        "  \"video\": \"%s\",\n" +
                        "  \"width\": %d,\n" +
                        "  \"height\": %d,\n" +
                        "  \"fps\": 30,\n" +
                        "  \"camera_id\": \"%s\",\n" +
                        "  \"sensor_orientation_deg\": %d,\n" +
                        "  \"display_rotation_deg\": %d,\n" +
                        "  \"orientation_hint_deg\": %d,\n" +
                        "  \"focal_length_mm\": %.3f,\n" +
                        "  \"sensor_width_mm\": %.3f,\n" +
                        "  \"sensor_height_mm\": %.3f,\n" +
                        "  \"focal_length_px\": %.1f,\n" +
                        "  \"gyro_sensor\": \"%s\",\n" +
                        "  \"gyro_hz\": %d,\n" +
                        "  \"gyro_samples\": %d,\n" +
                        "  \"gyro_units\": \"rad/s\",\n" +
                        "  \"csv_columns\": \"t_s,gx,gy,gz\",\n" +
                        "  \"t0\": \"mismo instante que el inicio de la grabacion (elapsedRealtimeNanos)\",\n" +
                        "  \"gcsv\": \"%s.gcsv (sidecar, lo carga Gyroflow solo)\",\n" +
                        "  \"nota\": \"Para estabilizar: abre el mp4 en Gyroflow (gratis) y exporta; DaVinci Resolve solo lee giroscopio de camaras Blackmagic\",\n" +
                        "  \"shake_max_rad_s\": %.3f,\n" +
                        "  \"shake_samples_over_0_5_rad_s\": %d\n" +
                        "}\n",
                videoName, lastVideoW, lastVideoH, cameraId, sensorOrientation, display,
                videoOrientation(), focalMm, sensorW, sensorH, focalPx,
                gyro == null ? "-" : gyro.sensorName(),
                gyro == null ? 0 : gyro.maxHz(), samples,
                videoName.replace(".mp4", ""),
                gyro == null ? 0f : gyro.maxMagnitudeRadS(),
                gyro == null ? 0L : gyro.overThresholdSamples());
    }

    // ------------------------------------------------------------------ ayudas

    public Rect cropRect() {
        if (activeArray == null) return null;
        float z = Math.max(1f, Math.min(settings.zoom, getMaxZoom()));
        int w = Math.round(activeArray.width() / z);
        int h = Math.round(activeArray.height() / z);
        int cx = activeArray.centerX();
        int cy = activeArray.centerY();
        int l = Math.max(activeArray.left, cx - w / 2);
        int t = Math.max(activeArray.top, cy - h / 2);
        int r = Math.min(activeArray.right, l + w);
        int bo = Math.min(activeArray.bottom, t + h);
        return new Rect(l, t, r, bo);
    }

    public int getPreviewRotation() {
        int display = activity.getWindowManager().getDefaultDisplay().getRotation() * 90;
        if (isFrontCamera()) return (sensorOrientation + display) % 360;
        return (sensorOrientation - display + 360) % 360;
    }

    public int jpegOrientation() {
        return videoOrientation();
    }

    public long clampExposure(long v) {
        Range<Long> r = getExposureRange();
        if (r == null) return v;
        return Math.max(r.getLower(), Math.min(r.getUpper(), v));
    }

    public int clampIso(int v) {
        Range<Integer> r = getIsoRange();
        if (r == null) return v;
        return Math.max(r.getLower(), Math.min(r.getUpper(), v));
    }

    public float clampFocus(float v) {
        float max = getMinFocusDistance();
        return Math.max(0f, Math.min(max, v));
    }

    public int clampEv(int v) {
        Range<Integer> r = getEvRange();
        if (r == null) return v;
        return Math.max(r.getLower(), Math.min(r.getUpper(), v));
    }

    public Range<Integer> getIsoRange() {
        return chars == null ? null : chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
    }

    public Range<Long> getExposureRange() {
        return chars == null ? null : chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
    }

    public Range<Integer> getEvRange() {
        return chars == null ? null : chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
    }

    public double getEvStep() {
        if (chars == null) return 1.0 / 3.0;
        Rational r = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        return r == null ? 1.0 / 3.0 : r.doubleValue();
    }

    public float getMinFocusDistance() {
        if (chars == null) return 0f;
        Float f = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        return f == null ? 0f : f;
    }

    /**
     * Tope de 2x a proposito: de aqui para arriba esto es recorte digital y la
     * imagen se deshace. El slider llega hasta aqui y no mas.
     */
    public float getMaxZoom() {
        if (chars == null) return 1f;
        Float f = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        float hal = f == null ? 1f : Math.max(1f, f);
        return Math.min(2f, hal);
    }

    private long zoomApplyMs = 0;
    private boolean zoomPending = false;

    /**
     * Zoom en vivo desde el slider: el recorte se aplica mientras arrastras,
     * pero sin mandar una peticion por pixel (eso hacia que saltara al soltar).
     */
    public void setZoomLive(final float z) {
        settings.zoom = Math.max(1f, Math.min(getMaxZoom(), z));
        long now = SystemClock.uptimeMillis();
        if (now - zoomApplyMs >= 40) {
            zoomApplyMs = now;
            apply();
        } else if (!zoomPending) {
            zoomPending = true;
            cam.postDelayed(() -> {
                zoomPending = false;
                zoomApplyMs = SystemClock.uptimeMillis();
                apply();
            }, 45);
        }
    }

    public boolean hasCap(int cap) {
        if (chars == null) return false;
        int[] caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (caps == null) return false;
        for (int c : caps) if (c == cap) return true;
        return false;
    }

    public boolean hasManualSensor() {
        return hasCap(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR);
    }

    public boolean hasManualPost() {
        return hasCap(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING);
    }

    public boolean hasEis() {
        if (chars == null) return false;
        int[] modes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
        if (modes == null) return false;
        for (int m : modes) if (m == CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) return true;
        return false;
    }

    /**
     * Pone SCALER_ROTATE_AND_CROP_NONE si el HAL lo soporta.
     * La clave solo existe desde API 31: en Android 10-12 se omite (el HAL
     * no rota solo, asi que no hace falta desactivarlo ahi).
     */
    private void setRotateAndCropNone(CaptureRequest.Builder b) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !supportsRotateAndCrop()) return;
        b.set(CaptureRequest.SCALER_ROTATE_AND_CROP,
                CameraMetadata.SCALER_ROTATE_AND_CROP_NONE);
    }

    /** true si el HAL sabe de rotate-and-crop (Samsung lo usa para girar el preview solo). */
    public boolean supportsRotateAndCrop() {
        if (chars == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        int[] modes = chars.get(CameraCharacteristics.SCALER_AVAILABLE_ROTATE_AND_CROP_MODES);
        if (modes == null) return false;
        for (int m : modes) if (m == CameraMetadata.SCALER_ROTATE_AND_CROP_NONE) return true;
        return false;
    }

    /** Rango de fps mas cercano al pedido (para que el video vaya a 24/30/60 de verdad). */
    public Range<Integer> fpsRange(int fps) {
        if (chars == null) return null;
        Range<Integer>[] ranges = chars.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (ranges == null) return null;
        Range<Integer> exact = null, best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Range<Integer> r : ranges) {
            int up = r.getUpper();
            if (up == fps && r.getLower() <= fps) {
                if (exact == null || r.getLower() > exact.getLower()) exact = r;
            }
            int score = Math.abs(up - fps) * 10 + Math.abs(r.getLower() - fps);
            if (score < bestScore) {
                bestScore = score;
                best = r;
            }
        }
        return exact != null ? exact : best;
    }

    /** Fuerza un rango exacto aunque el HAL no lo anuncie (para probar 60 fps). */
    public Range<Integer> forcedFpsRange(int fps) {
        return new Range<>(fps, fps);
    }

    private Range<Integer>[] fpsRanges() {
        if (chars == null) return null;
        try {
            return chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        } catch (Exception e) {
            return null;
        }
    }

    /** Fps maximo que anuncia el HAL (en este A16 son 30 en Camera2). */
    public int maxFps() {
        Range<Integer>[] ranges = fpsRanges();
        if (ranges == null) return 30;
        int m = 0;
        for (Range<Integer> r : ranges) m = Math.max(m, r.getUpper());
        return m <= 0 ? 30 : m;
    }

    /** true si el sensor puede entregar ese framerate de verdad. */
    public boolean supportsFps(int fps) {
        Range<Integer>[] ranges = fpsRanges();
        if (ranges == null) return fps <= maxFps();
        for (Range<Integer> r : ranges) if (r.getUpper() >= fps) return true;
        return false;
    }

    /**
     * Rango fijo [fps,fps] si el HAL lo tiene: asi la camara no baja sola a 8-30
     * en cuanto baja la luz y el video sale a los fps que dice la app.
     */
    public Range<Integer> fixedFpsRange(int fps) {
        Range<Integer>[] ranges = fpsRanges();
        if (ranges != null) {
            for (Range<Integer> r : ranges) {
                if (r.getLower() == fps && r.getUpper() == fps) return r;
            }
        }
        Range<Integer> near = fpsRange(fps);
        return near != null ? near : new Range<>(fps, fps);
    }

    /** Framerate real que aplicara el HAL para ese fps pedido. */
    public String fpsSummary(int fps) {
        Range<Integer> r = fpsRange(fps);
        return r == null ? (fps + " fps") : (r.getLower() + "-" + r.getUpper() + " fps");
    }

    public String fpsRangesText() {
        if (chars == null) return "-";
        Range<Integer>[] ranges = chars.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (ranges == null) return "-";
        StringBuilder sb = new StringBuilder();
        for (Range<Integer> r : ranges) {
            if (sb.length() > 0) sb.append(" ");
            sb.append(r.getLower()).append("-").append(r.getUpper());
        }
        return sb.toString();
    }

    public String videoSizesText() {
        try {
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map == null ? null : map.getOutputSizes(MediaRecorder.class);
            if (sizes == null) return "-";
            StringBuilder sb = new StringBuilder();
            for (Size s : sizes) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(s.getWidth()).append("x").append(s.getHeight());
            }
            return sb.toString();
        } catch (Exception e) {
            return "-";
        }
    }

    public boolean hasRaw() {
        return rawSize != null;
    }

    /**
     * true si ese tamano de video se puede grabar a esos fps segun el HAL
     * (duracion minima de frame que anuncia StreamConfigurationMap).
     * En el A16 el 4K no baja de ~33 ms, asi que 60 fps queda fuera solo
     * en 4K; en un gama alta con 4K60 real el tamano pasa el corte.
     * 5% de margen por redondeos del HAL (33333400 ns a 30 fps, p. ej.).
     */
    public boolean sizeSupportsFps(Size s, int fps) {
        if (s == null || fps <= 0) return false;
        try {
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) return fps <= maxFps();
            long min = map.getOutputMinFrameDuration(MediaRecorder.class, s);
            if (min <= 0) return fps <= maxFps();
            return min <= (1000000000L / fps) * 21 / 20;
        } catch (Exception e) {
            return fps <= maxFps();
        }
    }

    public boolean hasOis() {
        if (chars == null) return false;
        int[] modes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
        if (modes == null) return false;
        for (int m : modes) if (m == CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) return true;
        return false;
    }

    /** Modo AF del HAL para el modo pedido, con lo que haya disponible. */
    private int afModeFor(int mode) {
        int[] avail = chars == null ? null
                : chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if (avail != null) {
            if (mode == AF_SINGLE) {
                for (int m : avail) if (m == CameraMetadata.CONTROL_AF_MODE_AUTO) return m;
            } else {
                // el continuo de foto reenfoca mucho mas rapido que el de video
                // (que espera a que la escena este quieta): es el que usa Open
                // Camera por defecto. Se prefiere y se cae al de video si no esta.
                for (int m : avail) if (m == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) return m;
                for (int m : avail) if (m == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) return m;
            }
            for (int m : avail) if (m == CameraMetadata.CONTROL_AF_MODE_AUTO) return m;
        }
        return CameraMetadata.CONTROL_AF_MODE_OFF;
    }

    private static String afModeName(int m) {
        switch (m) {
            case CameraMetadata.CONTROL_AF_MODE_AUTO: return "AUTO";
            case CameraMetadata.CONTROL_AF_MODE_MACRO: return "MACRO";
            case CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO: return "CONTINUOUS_VIDEO";
            case CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE: return "CONTINUOUS_PICTURE";
            case CameraMetadata.CONTROL_AF_MODE_EDOF: return "EDOF";
            default: return "OFF";
        }
    }

    public String afModeLabel() {
        switch (settings.afMode) {
            case AF_SINGLE: return "AF-S";
            case AF_INFINITY: return "infinito";
            case AF_MANUAL: return "manual " + fmtFocus(settings.focusDiopters);
            default: return "AF-C";
        }
    }

    public String afModeShort() {
        switch (settings.afMode) {
            case AF_SINGLE: return "AFS";
            case AF_INFINITY: return "\u221e";
            case AF_MANUAL: return "MAN";
            default: return "AFC";
        }
    }

    public String getLevelName() {
        if (chars == null) return "?";
        Integer l = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
        if (l == null) return "?";
        switch (l) {
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY: return "LEGACY";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED: return "LIMITED";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL: return "FULL";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3: return "LEVEL_3";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL: return "EXTERNAL";
            default: return "DESCONOCIDO";
        }
    }

    public Size getPreviewSize() { return previewSize; }
    public int getSensorOrientation() { return sensorOrientation; }
    public Size getJpegSize() { return jpegSize; }
    public Size getRawSize() { return rawSize; }
    public String getCameraId() { return cameraId; }
    public CameraCharacteristics getChars() { return chars; }

    public static String fmtShutter(long ns) {
        if (ns <= 0) return "auto";
        double s = ns / 1_000_000_000.0;
        if (s >= 1.0) return String.format(Locale.US, "%.2f s", s);
        return "1/" + Math.round(1.0 / s) + " s";
    }

    public static String fmtFocus(float diopters) {
        if (diopters <= 0.0001f) return "inf";
        double m = 1.0 / diopters;
        if (m < 1.0) return Math.round(m * 100) + " cm";
        return String.format(Locale.US, "%.1f m", m);
    }

    public String settingsSummary() {
        StringBuilder sb = new StringBuilder();
        if (settings.manualAe) {
            sb.append("ISO ").append(settings.iso).append(" · ").append(fmtShutter(settings.exposureNs));
        } else {
            sb.append("AE auto");
            if (settings.evSteps != 0) {
                sb.append(String.format(Locale.US, " %+.1fEV", settings.evSteps * getEvStep()));
            }
        }
        sb.append(" · ");
        if (settings.manualWb) sb.append(settings.kelvin).append("K");
        else sb.append("AWB auto");
        sb.append(" · ").append(String.format(Locale.US, "%.1fx", settings.zoom));
        return sb.toString();
    }

    // ------------------------------------------------------------------ info

    public String describe() {
        if (chars == null) return "Sin datos de camara";
        StringBuilder sb = new StringBuilder();
        sb.append("CAMARA ").append(cameraId).append("\n");
        sb.append("Nivel Camera2: ").append(getLevelName()).append("\n");
        sb.append("Capacidades: ").append(capabilitiesText()).append("\n");
        sb.append("Sensor: ").append(chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)).append("\n");
        sb.append("Array activo: ").append(activeArray).append("\n");
        sb.append("Orientacion sensor: ").append(sensorOrientation).append("\n");
        sb.append("ISO: ").append(getIsoRange()).append("\n");
        sb.append("Exposicion (ns): ").append(getExposureRange()).append("\n");
        sb.append("EV: ").append(getEvRange()).append(" paso ").append(getEvStep()).append("\n");
        sb.append("Foco minimo (diop): ").append(getMinFocusDistance())
                .append("  (").append(fmtFocus(getMinFocusDistance())).append(")\n");
        sb.append("Zoom max: ").append(getMaxZoom()).append("\n");
        sb.append("OIS: ").append(hasOis()).append("  Flash: ").append(hasFlash()).append("\n");
        sb.append("AF modos: ").append(afModesText()).append("\n");
        sb.append("AE modos: ").append(aeModesText()).append("\n");
        sb.append("AWB modos: ").append(awbModesText()).append("\n");
        sb.append("JPEG: ").append(sizeText(jpegSize)).append("\n");
        sb.append("RAW: ").append(rawSize == null ? "no" : sizeText(rawSize)).append("\n");
        sb.append("Preview: ").append(sizeText(previewSize)).append("\n");
        sb.append("Aperturas: ").append(arrayText(chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES))).append("\n");
        sb.append("Focales: ").append(arrayText(chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS))).append("\n");
        sb.append("Regiones AF/AE: ")
                .append(chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF)).append("/")
                .append(chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE)).append("\n");
        return sb.toString();
    }

    public boolean flashAvailable() {
        return hasFlash();
    }

    private boolean hasFlash() {
        Boolean b = chars == null ? null : chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
        return b != null && b;
    }

    private String sizeText(Size s) {
        return s == null ? "-" : s.getWidth() + "x" + s.getHeight()
                + " (" + String.format(Locale.US, "%.1f", s.getWidth() * s.getHeight() / 1_000_000.0) + " MP)";
    }

    private String arrayText(float[] a) {
        if (a == null) return "-";
        StringBuilder sb = new StringBuilder();
        for (float f : a) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(String.format(Locale.US, "%.2f", f));
        }
        return sb.toString();
    }

    private String capabilitiesText() {
        int[] caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (caps == null) return "-";
        StringBuilder sb = new StringBuilder();
        for (int c : caps) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(capName(c));
        }
        return sb.toString();
    }

    private String capName(int c) {
        switch (c) {
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE: return "BACKWARD_COMPATIBLE";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR: return "MANUAL_SENSOR";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING: return "MANUAL_POST_PROCESSING";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW: return "RAW";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING: return "PRIVATE_REPROCESSING";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS: return "READ_SENSOR_SETTINGS";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE: return "BURST_CAPTURE";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING: return "YUV_REPROCESSING";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT: return "DEPTH_OUTPUT";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO: return "HIGH_SPEED_VIDEO";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MOTION_TRACKING: return "MOTION_TRACKING";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA: return "LOGICAL_MULTI_CAMERA";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME: return "MONOCHROME";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_SECURE_IMAGE_DATA: return "SECURE_IMAGE_DATA";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA: return "SYSTEM_CAMERA";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_OFFLINE_PROCESSING: return "OFFLINE_PROCESSING";
            case CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR: return "ULTRA_HIGH_RES";
            default: return "CAP_" + c;
        }
    }

    private String afModesText() {
        int[] modes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if (modes == null) return "-";
        StringBuilder sb = new StringBuilder();
        for (int m : modes) {
            if (sb.length() > 0) sb.append(", ");
            switch (m) {
                case CameraMetadata.CONTROL_AF_MODE_OFF: sb.append("OFF"); break;
                case CameraMetadata.CONTROL_AF_MODE_AUTO: sb.append("AUTO"); break;
                case CameraMetadata.CONTROL_AF_MODE_MACRO: sb.append("MACRO"); break;
                case CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO: sb.append("CONT_VIDEO"); break;
                case CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE: sb.append("CONT_PICTURE"); break;
                case CameraMetadata.CONTROL_AF_MODE_EDOF: sb.append("EDOF"); break;
                default: sb.append(m);
            }
        }
        return sb.toString();
    }

    private String aeModesText() {
        int[] modes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
        if (modes == null) return "-";
        StringBuilder sb = new StringBuilder();
        for (int m : modes) {
            if (sb.length() > 0) sb.append(", ");
            switch (m) {
                case CameraMetadata.CONTROL_AE_MODE_ON: sb.append("ON"); break;
                case CameraMetadata.CONTROL_AE_MODE_OFF: sb.append("OFF"); break;
                case CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH: sb.append("AUTO_FLASH"); break;
                case CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH: sb.append("ALWAYS_FLASH"); break;
                case CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE: sb.append("REDEYE"); break;
                default: sb.append(m);
            }
        }
        return sb.toString();
    }

    private String awbModesText() {
        int[] modes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
        if (modes == null) return "-";
        StringBuilder sb = new StringBuilder();
        for (int m : modes) {
            if (sb.length() > 0) sb.append(", ");
            switch (m) {
                case CameraMetadata.CONTROL_AWB_MODE_AUTO: sb.append("AUTO"); break;
                case CameraMetadata.CONTROL_AWB_MODE_OFF: sb.append("OFF"); break;
                case CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT: sb.append("INCANDESCENT"); break;
                case CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT: sb.append("FLUORESCENT"); break;
                case CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT: sb.append("WARM_FLUOR"); break;
                case CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT: sb.append("DAYLIGHT"); break;
                case CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT: sb.append("CLOUDY"); break;
                case CameraMetadata.CONTROL_AWB_MODE_TWILIGHT: sb.append("TWILIGHT"); break;
                case CameraMetadata.CONTROL_AWB_MODE_SHADE: sb.append("SHADE"); break;
                default: sb.append(m);
            }
        }
        return sb.toString();
    }

    public void dump() {
        String text = describe();
        Log.i(TAG, "=== DIAGNOSTICO ===\n" + text);
        try {
            File dir = activity.getExternalFilesDir("probe");
            if (dir != null) {
                dir.mkdirs();
                File f = new File(dir, "cameras.txt");
                try (FileWriter w = new FileWriter(f, false)) {
                    w.write(text);
                }
                Log.i(TAG, "Diagnostico escrito en " + f.getAbsolutePath());
            }
        } catch (Exception e) {
            Log.w(TAG, "no pude escribir diagnostico", e);
        }
    }

    // ------------------------------------------------------------------ guardado

    private void onJpeg(ImageReader reader) {
        Image img;
        try {
            img = reader.acquireNextImage();
        } catch (Exception e) {
            return;
        }
        if (img == null) return;
        final String tag = probeTag;
        io.execute(() -> {
            try {
                ByteBuffer buf = img.getPlanes()[0].getBuffer();
                byte[] data = new byte[buf.remaining()];
                buf.get(data);
                if (tag != null) {
                    double[] st = analyze(data);
                    p("   foto " + tag + " -> " + statsText(st));
                    if (tag.startsWith("00")) stAuto = st;
                    else if (tag.startsWith("01")) stAeLong = st;
                    else if (tag.startsWith("02")) stAeFast = st;
                    else if (tag.startsWith("03")) stWb2800 = st;
                    else if (tag.startsWith("04")) stWb9000 = st;
                    else if (tag.startsWith("05")) stFocusInf = st;
                    else if (tag.startsWith("06")) stFocusMacro = st;
                    else if (tag.startsWith("07")) stWarm = st;
                    else if (tag.startsWith("08")) stCool = st;
                    else if (tag.startsWith("09")) stInc = st;
                    else if (tag.startsWith("10")) stDay = st;
                    saveBytes("sonda_" + tag + "_" + stamp() + ".jpg", "image/jpeg", data);
                    return;
                }
                String name = "CamFerL_" + stamp() + ".jpg";
                Uri uri = saveBytes(name, "image/jpeg", data);
                final String path = uri != null ? uri.toString() : name;
                main.post(() -> listener.onSaved(path, false));
            } catch (Exception e) {
                main.post(() -> listener.onError("JPG: " + e.getMessage()));
            } finally {
                img.close();
            }
        });
    }

    /** Media RGB, luma y detalle de una foto (para comparar si el HAL obedecio). */
    private double[] analyze(byte[] jpeg) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 8;
        Bitmap bm = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        if (bm == null) return new double[]{0, 0, 0, 0, 0, 0, 0};
        int w = bm.getWidth();
        int h = bm.getHeight();
        int[] row = new int[w];
        int[] prevLum = null;
        long r = 0, g = 0, b = 0, l = 0;
        double detail = 0;
        long n = 0;
        for (int y = 0; y < h; y++) {
            bm.getPixels(row, 0, w, 0, y, w, 1);
            int[] lumRow = new int[w];
            for (int x = 0; x < w; x++) {
                int c = row[x];
                int rr = (c >> 16) & 255;
                int gg = (c >> 8) & 255;
                int bb = c & 255;
                r += rr;
                g += gg;
                b += bb;
                int lum = (rr * 299 + gg * 587 + bb * 114) / 1000;
                lumRow[x] = lum;
                l += lum;
                if (prevLum != null && x > 0) {
                    detail += Math.abs(lum - prevLum[x]) + Math.abs(lum - lumRow[x - 1]);
                }
                n++;
            }
            prevLum = lumRow;
        }
        bm.recycle();
        if (n == 0) return new double[]{0, 0, 0, 0, 0, 0, 0};
        return new double[]{r / (double) n, g / (double) n, b / (double) n,
                l / (double) n, detail / (double) n, w, h};
    }

    private String statsText(double[] st) {
        return String.format(Locale.US, "%.0fx%.0f R=%.0f G=%.0f B=%.0f luma=%.0f detalle=%.2f",
                st[5], st[6], st[0], st[1], st[2], st[3], st[4]);
    }

    private void onRaw(ImageReader reader) {
        Image img;
        try {
            img = reader.acquireNextImage();
        } catch (Exception e) {
            return;
        }
        if (img == null) return;
        if (lastStillResult == null) {
            // el resultado de la captura puede llegar un instante despues
            if (pendingRaw != null) pendingRaw.close();
            pendingRaw = img;
            return;
        }
        saveRawImage(img, lastStillResult);
    }

    private void saveRawImage(Image img, TotalCaptureResult result) {
        io.execute(() -> {
            try {
                String name = "CamFerL_" + stamp() + ".dng";
                DngCreator dng = new DngCreator(chars, result);
                dng.setOrientation(jpegOrientation());
                dng.setDescription("CamFerL RAW");
                Uri uri = insert(name, "image/x-adobe-dng");
                if (uri != null) {
                    try (OutputStream os = openOut(uri)) {
                        if (os != null) dng.writeImage(os, img);
                    }
                    publish(uri);
                } else {
                    File dir = new File(activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "CamFerL");
                    dir.mkdirs();
                    File f = new File(dir, name);
                    try (FileOutputStream fos = new FileOutputStream(f)) {
                        dng.writeImage(fos, img);
                    }
                    uri = Uri.fromFile(f);
                }
                final String path = uri.toString();
                main.post(() -> listener.onSaved(path, true));
            } catch (Exception e) {
                main.post(() -> listener.onError("DNG: " + e.getMessage()));
            } finally {
                img.close();
            }
        });
    }

    private Uri saveBytes(String name, String mime, byte[] data) {
        Uri uri = insert(name, mime);
        if (uri != null) {
            try {
                try (OutputStream os = openOut(uri)) {
                    if (os != null) {
                        os.write(data);
                    }
                }
                publish(uri);
                return uri;
            } catch (Exception e) {
                Log.w(TAG, "escribir jpeg", e);
            }
        }
        try {
            File dir = new File(activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "CamFerL");
            dir.mkdirs();
            File f = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(data);
            }
            return Uri.fromFile(f);
        } catch (Exception e) {
            main.post(() -> listener.onError("No pude guardar: " + e.getMessage()));
            return null;
        }
    }

    private Uri insert(String name, String mime) {
        try {
            if (StorageCompat.legacy()) {
                File dir = StorageCompat.picturesDirLegacy();
                if (!dir.exists() && !dir.mkdirs()) {
                    dir = new File(activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "CamFerL");
                    if (dir == null) return null;
                    dir.mkdirs();
                }
                File f = new File(dir, name);
                if (!f.exists() && !f.createNewFile()) return null;
                return Uri.fromFile(f);
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/CamFerL");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            return activity.getContentResolver().insert(
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        } catch (Exception e) {
            Log.w(TAG, "insert", e);
            return null;
        }
    }

    private void publish(Uri uri) {
        try {
            if (uri.getScheme() != null && "file".equals(uri.getScheme())) {
                StorageCompat.scan(activity, new File(uri.getPath()));
                return;
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            activity.getContentResolver().update(uri, v, null, null);
        } catch (Exception ignored) {}
    }

    /**
     * Nombre del archivo con lo que de verdad lleva dentro: 4K_4080x2296_30fps.
     * Se mide el MP4 ya cerrado porque el HAL a veces entrega 4080x2296 cuando
     * se le piden 3840x2160, y asi el nombre nunca miente.
     */
    private String videoFileName(File f) {
        int w = lastVideoW, h = lastVideoH, fps = settings.videoFps;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            int vw = metaInt(r, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            int vh = metaInt(r, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            int frames = metaInt(r, MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT);
            long dur = metaInt(r, MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (vw > 0 && vh > 0) {
                w = vw;
                h = vh;
            }
            if (frames > 0 && dur > 0) {
                // se redondea a la velocidad estandar mas cercana (29,5 -> 30)
                float real = frames * 1000f / dur;
                int[] std = {24, 25, 30, 50, 60};
                int picked = Math.round(real);
                float bestD = Float.MAX_VALUE;
                for (int s : std) {
                    float d = Math.abs(real - s);
                    // el mas cercano, no el ultimo que entre en el 6 %
                    if (d <= s * 0.06f && d < bestD) { bestD = d; picked = s; }
                }
                if (picked > 0) fps = picked;
            }
        } catch (Exception e) {
            Log.w(TAG, "medir el video para el nombre", e);
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
        String res = w >= 3800 ? "4K" : w >= 2500 ? "1440p" : w >= 1900 ? "1080p"
                : w >= 1200 ? "720p" : "SD";
        String base = "CamFerL_" + res + "_" + w + "x" + h + "_" + fps + "fps";
        File dir = f.getParentFile();
        String name = base + ".mp4";
        int i = 2;
        while (dir != null && new File(dir, name).exists()) {
            name = base + "_" + (i++) + ".mp4";
        }
        return name;
    }

    private int metaInt(MediaMetadataRetriever r, int key) {
        try {
            String v = r.extractMetadata(key);
            return v == null ? 0 : (int) Long.parseLong(v.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
    }

    private void fail(String msg) {
        opening = false;
        Log.e(TAG, msg);
        main.post(() -> listener.onError(msg));
    }
}
