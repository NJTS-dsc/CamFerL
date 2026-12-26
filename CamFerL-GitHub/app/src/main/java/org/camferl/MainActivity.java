package org.camferl;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.content.ContentUris;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;
import android.widget.Toast;

import java.util.Locale;
import java.util.function.IntConsumer;

public class MainActivity extends Activity implements CameraEngine.Listener {

    private static final int REQ_CAMERA = 10;
    private static final int REQ_PERMS = 11;
    private static final int ACCENT = 0xFFFFB74D;

    private PreviewTextureView preview;
    private OverlayView overlay;
    private CameraEngine engine;

    private TextView status;
    private TextView infoText;
    private ScrollView infoScroll;
    private Button btnShareInfo;
    private LinearLayout panel;
    private TextView resText;

    private CheckBox cbAe, cbAf, cbWb, cbOis, cbEis, cbGyro, cbRaw;
    private LinearLayout sheetBox, manualHost;
    private int storageTarget = 0;          // 0 = memoria interna, 1 = tarjeta SD
    private Button btnStore, btnBlock, btnStoreSd;
    private int blockMinutes = 0;           // 0 = sin bloques: un archivo por grabacion
    private boolean splitContinue = false;  // tras guardar parte, arrancar la siguiente
    private int nextPart = 0;               // numero de parte de la siguiente grabacion
    private int battStartPct = -1;
    private long battStartMs = 0;
    private float battRatePctMin = 0f;      // %/min medido grabando
    private android.media.ToneGenerator beeper;
    private SeekBar sbIso, sbShutter, sbEv, sbFocus, sbWb, sbTint, sbZoom;
    private Button btnManual, btnGrid, btnTimer, btnRaw, btnInfo, btnDump, btnShoot, btnProbe,
            btnMode, btnVideoRes, btnFps, btnGuides;
    private ScrollView rightCol;
    private LinearLayout ctlStrip;
    private LinearLayout ctlChipRow;
    private HorizontalScrollView ctlChipScroll;
    private TextView lblCtl;
    private SeekBar sbCtl;
    private Button btnCtlAuto;
    private LinearLayout hudRow, tcRowPortrait, tcWrapBox, railBox;
    private LinearLayout bottomBar, btnRow;
    private View railSp1, railSp2;
    private FrameLayout rootView;
    private FrameLayout.LayoutParams ctlLp;
    private int forcedRot = -1;
    private String activeCtl = "";
    private TextView lblZoom;
    private TextView vLens, vFps, vShut, vTimecode, vIso, vWb, vTint, vBadgeRes;
    private Button btnRailFocus, btnRailEv, btnRailZebra, btnRailVideos, btnRailGear, btnRailFlash;
    private View quickSheet;
    private View sheetScrim;
    private boolean zebraOn = false, peakOn = false, histoOn = false;
    private boolean levelOn = true;
    // umbrales ajustables (antes eran constantes fijas)
    private int zebraLuma = 235, peakEdge = 55;
    // cuentagotas de WB: el siguiente toque en el preview toma el blanco ahi
    private boolean wbPickMode = false;
    // referencia del verde para pantalla verde
    private boolean greenRef = false;
    private float greenRefRatio = 0f;
    private boolean fillOn = false;
    private CheckBox cbFill;
    private boolean aeLocked = false, wbLocked = false;
    private View hudTopBar;
    private float guideAspect = 0f;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SensorManager sensors;
    private SensorEventListener levelListener;
    private android.view.OrientationEventListener orientationListener;
    private int lastDeviceRot = -1;
    private int pendingRot = -1, rotHits = 0;
    private float tiltSmooth = Float.NaN;
    private float gyroRollRad = Float.NaN;
    private long lastGyroNs = 0;
    private long lastAccelNs = 0;

    private boolean uiInit = false;
    private boolean rawOn = false;
    private int timerSec = 0;
    private boolean autoProbe = false;
    private boolean videoMode = false;
    private boolean recUi = false;
    private long recStartMs = 0;
    // por defecto 4K: se cambia con el badge de resolucion cuando haga falta
    private boolean want4k = true;
    /** 0 = giro automatico, 1 = horizontal fija, 2 = horizontal fija al reves. */
    private int orientLock = 0;
    // candaditos del HUD: cada celda tiene el suyo para fijar ese ajuste
    private final java.util.HashMap<String, TextView> lockIcons = new java.util.HashMap<>();
    private boolean fpsLocked = false, lensLocked = false;
    private boolean openGate = false;
    /** Timelapse / tomas largas: 1080p fijo, 30 o 60 fps. */
    private boolean timelapse = false;
    // como estabamos antes de entrar en timelapse, para volver igual al apagarlo
    private boolean preTl4k = true;
    private boolean preTlGate = false;
    private int preTlFps = 30;
    /** Modo taller: HUD fuera y brillo al minimo. */
    private boolean tallerOn = false;
    private LinearLayout hudTop;
    private FrameLayout.LayoutParams hudTopLp;
    private LinearLayout vBadgeWrap;
    private TextView vBat;
    // barra del micro en el HUD + su menu de audio
    private MicMeterView micMeter;
    private MicMeter micMeterThread;
    private String micMeterDev = "";
    private int micMeterLevel = 0;
    private boolean micTestRunning = false;
    private android.widget.PopupWindow audioPopup;
    private ScrollView audioMenu;
    private TextView vAudioInfo;
    private Button btnSrcCam, btnSrcMic, btnSrcVoice, btnSrcRaw;
    private Button btnBr128, btnBr192, btnBr256;
    private Button[] srcBtns;
    private Button[] gainBtns;
    private Button[] brBtns;
    private Button btnRawAudio;
    private int pAudioDev = -1;
    private LinearLayout devRow;
    private TextView vDevHint;
    private String devSig = "";
    private boolean devCallbackOn = false;
    private final android.media.AudioDeviceCallback devCallback =
            new android.media.AudioDeviceCallback() {
                @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) {
                    onInputsChanged();
                }
                @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) {
                    onInputsChanged();
                }
            };
    private static final int[] AUDIO_GAIN_VALS = {-12, -6, 0, 6, 12, 18, 24};
    private static final int[] AUDIO_BR_VALS = {128_000, 192_000, 256_000};

    // monitor por WiFi (servidor MJPEG dentro de la app)
    private MonitorServer monitor;
    private final MonitorVideo monVideo = new MonitorVideo();
    private TextView vMonitorUrl;
    private Button btnMonitor;
    private long lastMonMs = 0;
    private Button btnTaller;
    private Button btnResetHud;
    private Button btnLens;
    private Button btnZoomPreset;
    private int lensCountCached = -1;
    private FrameLayout videosOverlay, playerBox;
    private final java.util.Map<String, Bitmap> thumbCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService thumbExec =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    private LinearLayout videosListPane, videosListBox;
    private VideoView playerView;
    private TextView playerInfo;

    private Button btnSlow;
    private Button btnTonemap;
    private final Handler batHandler = new Handler(android.os.Looper.getMainLooper());
    private final Runnable batTick = new Runnable() {
        @Override public void run() { updateBattery(); batHandler.postDelayed(this, 15000); }
    };
    private Button btnAudio;
    private Button btnGain, btnMicSrc;
    private int pGain = 0;
    private int pSrc = android.media.MediaRecorder.AudioSource.CAMCORDER;
    private int pAudioBr = 128_000;
    // ultimo resultado de "Probar micro" (lo enseña tambien el monitor)
    private String micDev = "";
    private int micPeak = 0;
    private Button btnTimelapse;
    private boolean pAudio = false;
    private TextView vBadgeNext;

    private int videoTestSec = 0;
    private int photoTest = 0;
    /**
     * Ajuste manual del preview ("Girar preview 90"), uno por orientacion del
     * display (0, 90, 180, 270). Antes era un unico valor global: si lo tocabas
     * en horizontal, al volver a vertical el preview salia del reves.
     */
    private final int[] protoffByRot = new int[4];
    private int testFps = 0;
    private boolean test4k = false;
    private int testStopSec = 0;

    // ajustes guardados entre sesiones (se aplican cuando la camara esta lista)
    private boolean setupSaved = false;
    private boolean pWbManual = false, pWbLocked = false, pAeLocked = false, pGrid = true;
    private int pKelvin = 5200, pIso = 100, pFps = 30, pAfMode = CameraEngine.AF_CONTINUOUS;
    private long pExpNs = 8_000_000L;
    private float pTint = 0f;
    private RggbChannelVector pGains;

    private int isoMin = 100, isoMax = 3200;
    private long expMinNs = 1_000_000L, expMaxNs = 1_000_000_000L;
    private int evMin = -6, evMax = 6;
    private float focusMax = 0f;
    private float zoomMax = 1f;
    private double evStep = 1.0 / 3.0;
    private int kelvinMin = 2300, kelvinMax = 10000;

    private interface Fmt {
        String f(int p);
    }

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        autoProbe = getIntent() != null && getIntent().getBooleanExtra("probe", false);
        videoTestSec = getIntent() == null ? 0 : getIntent().getIntExtra("video_test", 0);
        photoTest = getIntent() == null ? 0 : getIntent().getIntExtra("photo_test", 0);
        // extra de prueba: arranca el monitor WiFi solo (para probarlo desde el PC)
        final boolean autoMonitor = getIntent() != null && getIntent().getBooleanExtra("monitor", false);
        if (autoMonitor) ui.postDelayed(() -> {
            if (monitor == null || !monitor.isRunning()) toggleMonitor();
        }, 2500);
        if (getIntent() != null && getIntent().getBooleanExtra("peak", false)) peakOn = true;
        if (getIntent() != null && getIntent().getBooleanExtra("zebra", false)) zebraOn = true;
        if (getIntent() != null && getIntent().getBooleanExtra("histo", false)) histoOn = true;
        for (int i = 0; i < 4; i++) {
            protoffByRot[i] = getIntent() != null && getIntent().hasExtra("prot")
                    ? getIntent().getIntExtra("prot", 0)
                    : getPreferences(MODE_PRIVATE).getInt("preview_offset_v5_" + i, 0);
        }
        testFps = getIntent() == null ? 0 : getIntent().getIntExtra("fps", 0);
        test4k = getIntent() != null && getIntent().getBooleanExtra("v4k", false);
        loadSetup();
        int forceRot = getIntent() == null ? -1 : getIntent().getIntExtra("force_rot", -1);
        forcedRot = forceRot;
        if (forceRot >= 0) {
            int[] modes = {android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE};
            setRequestedOrientation(modes[forceRot % 4]);
        } else {
            applyOrientationLock(false);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
        applyImmersive();

        engine = new CameraEngine(this, preview, this);
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        setupLevel();
        setupOrientation();

        boolean camOk = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        // el video es solo imagen por defecto: el micro solo se pide si se activa el audio
        boolean wantAudio = getPreferences(MODE_PRIVATE).getBoolean("s_audio", false);
        boolean audioOk = !wantAudio
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        engine.setAudioGranted(audioOk);
        if (!camOk || !audioOk) {
            requestPermissions(wantAudio
                    ? new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}
                    : new String[]{Manifest.permission.CAMERA}, REQ_PERMS);
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        // la interfaz rota con el telefono: el preview y el video siguen el giro real
        if (engine != null) {
            syncDeviceRotation();
            applyPreviewRotation();
            // la rotacion del display puede tardar un instante en reflejarse
            ui.postDelayed(this::applyPreviewRotation, 150);
            ui.postDelayed(this::applyPreviewRotation, 400);
            // al girar, la mascara anterior ya no vale: limpiar y recalcular
            overlay.setZebraMask(null);
            overlay.setPeakMask(null);
            overlay.setHistogram(null);
            ui.postDelayed(this::startAnalyzer, 350);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            engine.start();
        }
        if (sensors != null && levelListener != null) {
            sensors.registerListener(levelListener, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),
                    SensorManager.SENSOR_DELAY_UI);
        }
        updateGyroLevelRegistration();
        if (zebraOn || peakOn || histoOn || wbLookOn()) startAnalyzer();
        startOrientation();
        batHandler.removeCallbacks(batTick);
        batHandler.post(batTick);
        applyScreenBrightness();
        registerInputCallback();
        refreshMicBar();
    }

    @Override
    protected void onPause() {
        saveSetup();
        if (sensors != null && levelListener != null) sensors.unregisterListener(levelListener);
        stopOrientation();
        analyzing = false;
        ui.removeCallbacks(analyzer);
        ui.removeCallbacks(recTicker);
        ui.removeCallbacks(micRecTick);
        stopIdleMeter();
        hideAudioMenu();
        unregisterInputCallback();
        batHandler.removeCallbacks(batTick);
        // sin camara no hay preview que servir: el monitor se apaga solo
        ui.removeCallbacks(monitorTick);
        if (monitor != null && monitor.isRunning()) {
            monitor.stop();
            monVideo.stop();
            if (btnMonitor != null) btnMonitor.setText("Monitor WiFi: OFF");
            if (vMonitorUrl != null) vMonitorUrl.setVisibility(View.GONE);
        }
        engine.stop();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS || requestCode == REQ_CAMERA) {
            boolean cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
            boolean audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            engine.setAudioGranted(audio);
            if (cam) {
                engine.start();
            } else {
                toast("Sin permiso de camara no se puede usar");
            }
            // el permiso del micro cambia la barra del HUD y el menu de audio
            ui.post(() -> {
                refreshMicBar();
                refreshAudioMenu();
            });
        }
    }

    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(Color.BLACK);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        setContentView(root);

        preview = new PreviewTextureView(this);
        // por defecto se recorta para llenar la pantalla: si no, el 16:9 sale
        // deformado al estirarse al hueco del movil (sobre todo en vertical)
        fillOn = getPreferences(MODE_PRIVATE).getBoolean("preview_fill", true);
        preview.setFillScreen(fillOn);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        root.addView(preview, plp);
        preview.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                if (engine == null) return;
                engine.setSurface(st);
                engine.start();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (engine != null) {
                    engine.stop();
                    engine.setSurface(null);
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        preview.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_UP) {
                v.performClick();
                if (engine == null) return true;
                float nx = e.getX() / Math.max(1, v.getWidth());
                float ny = e.getY() / Math.max(1, v.getHeight());
                int[] loc = new int[2];
                overlay.getLocationOnScreen(loc);
                overlay.showFocus(e.getRawX() - loc[0], e.getRawY() - loc[1]);
                if (wbPickMode) {
                    wbPickMode = false;
                    sampleWhiteBalance(nx, ny);
                } else {
                    engine.tapFocus(nx, ny);
                }
            }
            return true;
        });

        overlay = new OverlayView(this);
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---------------- HUD SUPERIOR (estilo Blackmagic Camera) ----------------
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackgroundColor(0xB8000000);
        top.setPadding(dp(8), dp(4), dp(6), dp(4));
        hudTopBar = top;

        // fila de datos; en vertical el timecode baja a su propia linea
        hudRow = new LinearLayout(this);
        hudRow.setOrientation(LinearLayout.HORIZONTAL);
        hudRow.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(hudRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tcRowPortrait = new LinearLayout(this);
        tcRowPortrait.setOrientation(LinearLayout.HORIZONTAL);
        tcRowPortrait.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        tcRowPortrait.setVisibility(View.GONE);
        top.addView(tcRowPortrait, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextSize(9);
        status.setTextColor(0xFFCFCFCF);
        status.setMaxLines(1);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setPadding(0, 0, dp(4), 0);
        status.setText("Iniciando...");

        // ---- Botones del HUD: todos juntos a la izquierda ----
        vLens = addHudCell(hudRow, "LENS", "26mm (1.0x)", v -> {
            if (lensLocked) { toast("Lente bloqueada: suelta el candadito"); return; }
            openCtl("zoom");
        });
        // el cambio de lente vive en la tira de zoom (flecha del numero):
        // un long-click aqui se comia el toque corto de toda la celda
        vFps = addHudCell(hudRow, "FPS", "30", v -> {
            if (fpsLocked) { toast("FPS bloqueado: suelta el candadito"); return; }
            toggleFpsDirect();
        });
        vShut = addHudCell(hudRow, "SHUTTER", "AUTO", v -> openCtl("shut"));
        vIso = addHudCell(hudRow, "ISO", "AUTO", v -> openCtl("iso"));
        vWb = addHudCell(hudRow, "WB", "AUTO", v -> openCtl("wb"));
        vTint = addHudCell(hudRow, "TINT", "0", v -> openCtl("tint"));

        // hueco libre: empuja el bloque de estado (micro + tiempo + bateria)
        // contra la derecha, al lado de la temperatura y la carga
        hudRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        btnZoomPreset = mini("1.0x \u21C4");
        btnZoomPreset.setTextSize(11);
        btnZoomPreset.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        btnZoomPreset.setTextColor(ACCENT);
        btnZoomPreset.setContentDescription("Preset de zoom/lente");
        btnZoomPreset.setOnClickListener(v -> cycleZoomPreset());
        hudRow.addView(btnZoomPreset, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));

        // ---- Bloque derecho: barra del micro (antes rotulo "CamFerL") + timecode ----
        LinearLayout tcWrap = new LinearLayout(this);
        tcWrap.setOrientation(LinearLayout.VERTICAL);
        tcWrap.setGravity(Gravity.CENTER);
        tcWrap.setPadding(dp(6), 0, dp(6), 0);
        micMeter = new MicMeterView(this);
        micMeter.setContentDescription("Nivel del microfono · tocar para ajustar el audio");
        micMeter.setOnClickListener(v -> toggleAudioMenu());
        // algo mas ancha que el timecode (17 sp mono con negrita mide ~125 dp)
        LinearLayout.LayoutParams meterLp = new LinearLayout.LayoutParams(dp(132), dp(19));
        meterLp.gravity = Gravity.CENTER_HORIZONTAL;
        meterLp.bottomMargin = dp(1);
        tcWrap.addView(micMeter, meterLp);
        vTimecode = new TextView(this);
        vTimecode.setText("00:00:00:00");
        vTimecode.setTextSize(17);
        vTimecode.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        vTimecode.setTextColor(0xFFEDEDED);
        // sin esto, en vertical el hueco con peso se queda a 0 px y el timecode
        // se parte letra a letra: la barra crece a 1000 px y todo se descoloca
        vTimecode.setSingleLine(true);
        tcWrap.addView(vTimecode);
        tcWrapBox = tcWrap;
        hudRow.addView(tcWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // bateria y temperatura de la bateria: pequeno, siempre a la vista
        vBat = new TextView(this);
        vBat.setTextSize(10);
        vBat.setSingleLine(true);
        vBat.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        vBat.setTextColor(0xFFEDEDED);
        vBat.setPadding(dp(4), 0, dp(6), 0);
        vBat.setOnClickListener(v -> toast(batteryReport()));
        hudRow.addView(vBat, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Badge de resolucion: arriba lo que GRABAS ahora, abajo lo que sale al tocar
        LinearLayout badgeWrap = new LinearLayout(this);
        badgeWrap.setOrientation(LinearLayout.VERTICAL);
        badgeWrap.setGravity(Gravity.CENTER);
        GradientDrawable bdg = new GradientDrawable();
        bdg.setColor(0xFFFFFFFF);
        bdg.setCornerRadius(dp(5));
        badgeWrap.setBackground(bdg);
        badgeWrap.setPadding(dp(6), dp(2), dp(6), dp(2));
        vBadgeRes = new TextView(this);
        vBadgeRes.setText("HD");
        vBadgeRes.setTextSize(12);
        vBadgeRes.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        vBadgeRes.setTextColor(0xFF000000);
        vBadgeRes.setGravity(Gravity.CENTER);
        vBadgeNext = new TextView(this);
        vBadgeNext.setText("→ 4K");
        vBadgeNext.setTextSize(8);
        vBadgeNext.setTextColor(0xFF1565C0);
        vBadgeNext.setGravity(Gravity.CENTER);
        badgeWrap.addView(vBadgeRes);
        badgeWrap.addView(vBadgeNext);
        badgeWrap.setOnClickListener(v -> toggleResDirect());
        vBadgeWrap = badgeWrap;
        hudRow.addView(badgeWrap);

        // el HUD no invade la columna derecha: se corta antes de la rail
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        topLp.rightMargin = dp(68);
        hudTopLp = topLp;
        root.addView(top, topLp);
        hudTop = top;

        // ---------------- COLUMNA DERECHA LIMPIA ----------------
        btnMode = pill("FOTO");
        btnMode.setVisibility(View.GONE);
        btnInfo = mini("INFO");
        btnProbe = mini("SONDA");
        btnDump = mini("LOG");
        btnManual = mini("MÁS");
        btnTimer = mini("T0");
        btnGrid = mini("GRID");
        btnRaw = mini("GUÍAS");

        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setBackgroundColor(0xCC080808);
        rail.setPadding(dp(4), dp(8), dp(4), dp(8));

        btnRailFocus = railBtn("AF");
        btnRailEv = railBtn("+EV");
        btnRailZebra = railBtn("ZEB");
        btnRailFlash = railBtn("LUZ");
        btnShoot = makeShutter();
        btnRailVideos = railBtn("\u25B6");
        btnRailVideos.setTextSize(13);
        btnRailVideos.setContentDescription("Ver videos");
        btnRailGear = railBtn("⚙");

        // toque: pasa por AFC -> AFS -> infinito -> manual; manteniendo: AF-C
        btnRailFocus.setOnClickListener(v -> cycleFocusMode());
        btnRailFocus.setOnLongClickListener(v -> {
            setAfMode(CameraEngine.AF_CONTINUOUS);
            engine.resetFocusRegion();
            toast("AF continuo al centro");
            return true;
        });

        btnRailEv.setOnClickListener(v -> openCtl("ev"));
        btnRailEv.setOnLongClickListener(v -> {
            aeLocked = !aeLocked;
            if (aeLocked) {
                if (!engine.lockExposure()) { aeLocked = false; toast("AE: aún sin medida"); }
                else toast("Exposición bloqueada (AE LOCK)");
            } else {
                engine.unlockExposure();
                toast("Exposición automatica (AE AUTO)");
            }
            refreshHud();
            return true;
        });

        btnRailZebra.setOnClickListener(v -> {
            if (!zebraOn && !peakOn) { zebraOn = true; peakOn = false; toast("Cebras ON"); }
            else if (zebraOn && !peakOn) { zebraOn = false; peakOn = true; toast("Focus Peaking ON"); }
            else if (!zebraOn && peakOn) { zebraOn = true; peakOn = true; toast("Cebras + Peaking ON"); }
            else { zebraOn = false; peakOn = false; toast("Monitor limpio"); }
            if (!zebraOn) overlay.setZebraMask(null);
            if (!peakOn) overlay.setPeakMask(null);
            startAnalyzer();
            refreshHud();
        });

        btnRailFlash.setOnClickListener(v -> {
            if (engine == null) return;
            if (!engine.flashAvailable()) { toast("Esta cámara no tiene flash"); return; }
            engine.settings.torch = !engine.settings.torch;
            engine.apply();
            refreshHud();
            toast(engine.settings.torch ? "Linterna encendida" : "Linterna apagada");
        });

        btnRailVideos.setOnClickListener(v -> showVideos());

        btnRailGear.setOnClickListener(v -> toggleQuickSheet());
        // mantenido: sale del modo taller (que deja la pantalla casi a oscuras)
        btnRailGear.setOnLongClickListener(v -> {
            if (!tallerOn) return false;
            setTaller(false);
            return true;
        });

        rail.addView(btnRailFocus);
        rail.addView(btnRailEv);
        rail.addView(btnRailZebra);
        rail.addView(btnRailFlash);
        View sp1 = new View(this);
        rail.addView(sp1, new LinearLayout.LayoutParams(1, 0, 1f));
        rail.addView(btnShoot);
        View sp2 = new View(this);
        rail.addView(sp2, new LinearLayout.LayoutParams(1, 0, 1f));
        rail.addView(btnRailGear);
        rail.addView(btnRailVideos);

        railBox = rail;
        railSp1 = sp1;
        railSp2 = sp2;
        root.addView(rail, new FrameLayout.LayoutParams(
                dp(68), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.CENTER_VERTICAL));

        // ---------------- BARRA INFERIOR (VERTICAL) ----------------
        // En vertical los botones bajan a una barra oscura abajo, con el
        // disparo centrado y el resto en fila encima, como en la referencia.
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomBar.setBackgroundColor(0xF0080808);
        bottomBar.setPadding(dp(6), dp(6), dp(6), dp(10));
        // En vertical la barra quedaba comida por el borde inferior (la
        // barra de navegacion/gestos se pinta encima): se le suma su alto
        // como padding y la tira de control sube lo mismo.
        bottomBar.setOnApplyWindowInsetsListener((v, insets) -> {
            // metodo clasico (el de tipos de insets es API 30 y el minSdk es 29)
            navBottomPx = insets.getSystemWindowInsetBottom();
            v.setPadding(dp(6), dp(6), dp(6), dp(10) + navBottomPx);
            if (ctlLp != null && ctlStrip != null) {
                ctlLp.bottomMargin = dp(portraitUi ? 152 : 10) + navBottomPx;
                ctlStrip.setLayoutParams(ctlLp);
            }
            if (sheetLp != null && quickSheet != null) {
                sheetLp.bottomMargin = dp(12) + navBottomPx;
                quickSheet.setLayoutParams(sheetLp);
            }
            return insets;
        });
        btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        bottomBar.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottomBar.setVisibility(View.GONE);
        root.addView(bottomBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        // ---------------- TIRA INFERIOR DEL CONTROL ACTIVO ----------------
        ctlStrip = new LinearLayout(this);
        ctlStrip.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable stripBg = new GradientDrawable();
        stripBg.setColor(0xE6101010);
        stripBg.setCornerRadius(dp(14));
        stripBg.setStroke(dp(1), 0x44FFFFFF);
        ctlStrip.setBackground(stripBg);
        ctlStrip.setPadding(dp(10), dp(4), dp(8), dp(4));

        // fila desplegable de presets de lente (0.5x / 1.0x / 2x), plegada
        // hasta tocar la flecha del numero de zoom
        ctlChipRow = new LinearLayout(this);
        ctlChipRow.setOrientation(LinearLayout.HORIZONTAL);
        ctlChipRow.setGravity(Gravity.LEFT);
        // desplazable en horizontal: en vertical las 7-8 pastillas no caben de una
        ctlChipScroll = new HorizontalScrollView(this);
        ctlChipScroll.setHorizontalScrollBarEnabled(false);
        ctlChipScroll.setVisibility(View.GONE);
        ctlChipScroll.addView(ctlChipRow);
        ctlStrip.addView(ctlChipScroll);

        LinearLayout ctlMain = new LinearLayout(this);
        ctlMain.setOrientation(LinearLayout.HORIZONTAL);
        ctlMain.setGravity(Gravity.CENTER_VERTICAL);
        ctlStrip.addView(ctlMain);

        lblCtl = new TextView(this);
        lblCtl.setTextColor(ACCENT);
        lblCtl.setTextSize(12);
        lblCtl.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        lblCtl.setMinWidth(dp(110));
        lblCtl.setPadding(0, 0, dp(6), 0);
        lblCtl.setOnClickListener(v -> {
            if ("zoom".equals(activeCtl) || "wb".equals(activeCtl)
                    || "iso".equals(activeCtl) || "shut".equals(activeCtl)) {
                toggleCtlChips();
            }
        });

        btnCtlAuto = mini("AUTO");
        Button bMinus = mini("-");
        Button bPlus = mini("+");
        Button bClose = mini("✕");
        sbCtl = new SeekBar(this);
        sbCtl.setMax(1000);
        sbCtl.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sbCtl.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sbCtl.setPadding(dp(6), 0, dp(6), 0);

        ctlMain.addView(lblCtl);
        ctlMain.addView(btnCtlAuto);
        ctlMain.addView(bMinus);
        ctlMain.addView(sbCtl, new LinearLayout.LayoutParams(dp(230),
                ViewGroup.LayoutParams.WRAP_CONTENT, 0f));
        ctlMain.addView(bPlus);
        ctlMain.addView(bClose);
        ctlStrip.setVisibility(View.GONE);

        FrameLayout.LayoutParams ctlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        ctlp.leftMargin = dp(12);
        ctlp.rightMargin = dp(80);
        ctlp.bottomMargin = dp(10);
        ctlLp = ctlp;
        root.addView(ctlStrip, ctlp);

        btnCtlAuto.setOnClickListener(v -> resetActiveCtlToAuto());
        bMinus.setOnClickListener(v -> nudgeCtl(-20));
        bPlus.setOnClickListener(v -> nudgeCtl(20));
        bClose.setOnClickListener(v -> { ctlStrip.setVisibility(View.GONE); activeCtl = ""; refreshHud(); });
        sbCtl.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                applyCtl(p);
            }

            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });

        lblZoom = new TextView(this);
        lblZoom.setVisibility(View.GONE);

        applyUiVisibility();
        buildQuickSheet(root);
        buildAudioMenu();
        // panel de controles
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xEE121212);
        panel.setPadding(dp(14), dp(10), dp(14), dp(20));

        ScrollView ps = new ScrollView(this);
        ps.setFillViewport(true);
        ps.addView(panel);
        panelLp = new FrameLayout.LayoutParams(
                dp(310), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.CENTER_VERTICAL);
        panelLp.topMargin = dp(52);
        panelLp.bottomMargin = dp(140);
        ps.setLayoutParams(panelLp);
        ps.setVisibility(View.GONE);
        root.addView(ps);
        this.panelScroll = ps;

        buildPanel();

        // Una sola hoja de ajustes: los controles del panel manual (sliders
        // de ISO/obturacion/foco/WB/zoom y la seccion de video) se mueven
        // dentro de la hoja, arriba del todo. panelScroll queda vacio y
        // siempre oculto; ya no hay que entrar en Ajustes -> Panel manual.
        if (manualHost != null) {
            while (panel.getChildCount() > 0) {
                View child = panel.getChildAt(0);
                panel.removeView(child);
                manualHost.addView(child);
            }
        }

        // diagnostico
        infoText = new TextView(this);
        infoText.setTextColor(0xFFE0E0E0);
        infoText.setTextSize(11);
        infoText.setTypeface(android.graphics.Typeface.MONOSPACE);
        infoText.setPadding(dp(14), dp(14), dp(14), dp(14));
        infoScroll = new ScrollView(this);
        infoScroll.setBackgroundColor(0xF0000000);
        infoScroll.addView(infoText);
        infoScroll.setVisibility(View.GONE);
        // tocar la INFO la cierra (antes no habia forma de salir); el toque
        // lo recibe el texto, no el ScrollView, por eso van los dos
        infoScroll.setOnClickListener(v -> {
            infoScroll.setVisibility(View.GONE);
            if (btnShareInfo != null) btnShareInfo.setVisibility(View.GONE);
        });
        infoText.setOnClickListener(v -> {
            infoScroll.setVisibility(View.GONE);
            if (btnShareInfo != null) btnShareInfo.setVisibility(View.GONE);
        });
        root.addView(infoScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        btnShareInfo = mini("Compartir");
        btnShareInfo.setTextSize(11);
        btnShareInfo.setVisibility(View.GONE);
        btnShareInfo.setOnClickListener(v -> shareInfo());
        FrameLayout.LayoutParams shareLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34), Gravity.BOTTOM | Gravity.END);
        shareLp.rightMargin = dp(14);
        shareLp.bottomMargin = dp(14);
        root.addView(btnShareInfo, shareLp);

        // ---------------- seccion de videos (lista + reproductor) ----------------
        videosOverlay = new FrameLayout(this);
        videosOverlay.setBackgroundColor(Color.BLACK);
        videosOverlay.setVisibility(View.GONE);
        videosListPane = new LinearLayout(this);
        videosListPane.setOrientation(LinearLayout.VERTICAL);
        LinearLayout vHead = new LinearLayout(this);
        vHead.setGravity(Gravity.CENTER_VERTICAL);
        vHead.setPadding(dp(12), dp(8), dp(12), dp(4));
        TextView vTitle = new TextView(this);
        vTitle.setText("Videos");
        vTitle.setTextColor(ACCENT);
        vTitle.setTextSize(15);
        vTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        vHead.addView(vTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnCloseVideos = mini("Cerrar");
        btnCloseVideos.setOnClickListener(v -> closeVideos());
        vHead.addView(btnCloseVideos);
        videosListPane.addView(vHead);
        videosListBox = new LinearLayout(this);
        videosListBox.setOrientation(LinearLayout.VERTICAL);
        videosListBox.setPadding(dp(12), dp(4), dp(12), dp(12));
        ScrollView vScroll = new ScrollView(this);
        vScroll.addView(videosListBox);
        videosListPane.addView(vScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        videosOverlay.addView(videosListPane, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        playerBox = new FrameLayout(this);
        playerBox.setVisibility(View.GONE);
        playerView = new VideoView(this);
        MediaController mediaCtl = new MediaController(this);
        mediaCtl.setAnchorView(playerView);
        playerView.setMediaController(mediaCtl);
        playerBox.addView(playerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        playerInfo = new TextView(this);
        playerInfo.setTextColor(0xFFEDEDED);
        playerInfo.setTextSize(11);
        playerInfo.setBackgroundColor(0xCC000000);
        playerInfo.setPadding(dp(10), dp(6), dp(10), dp(6));
        playerBox.addView(playerInfo, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        Button btnClosePlayer = mini("\u2715 Cerrar");
        btnClosePlayer.setOnClickListener(v -> closePlayer());
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34), Gravity.TOP | Gravity.END);
        closeLp.rightMargin = dp(10);
        closeLp.topMargin = dp(10);
        playerBox.addView(btnClosePlayer, closeLp);
        videosOverlay.addView(playerBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(videosOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // acciones
        btnInfo.setOnClickListener(v -> {
            if (infoScroll.getVisibility() == View.VISIBLE) {
                infoScroll.setVisibility(View.GONE);
                if (btnShareInfo != null) btnShareInfo.setVisibility(View.GONE);
            } else {
                infoText.setText(engine == null ? "Camara aun no lista..." : engine.describe());
                // la INFO tapa toda la pantalla: cerrar la hoja antes, si no
                // no habria forma de volver (el boton quedaria debajo)
                if (quickSheet != null && quickSheet.getVisibility() == View.VISIBLE) toggleQuickSheet();
                infoScroll.setVisibility(View.VISIBLE);
                if (btnShareInfo != null) btnShareInfo.setVisibility(View.VISIBLE);
            }
        });
        btnDump.setOnClickListener(v -> {
            if (engine == null) { toast("Camara aun no lista"); return; }
            engine.dump();
            toast("Diagnostico guardado en Logcat y en Android/data/org.camferl/files/probe");
        });
        btnProbe.setOnClickListener(v -> {
            if (engine == null) { toast("Camara aun no lista"); return; }
            infoText.setText("Sonda en curso: 7 pasos, ~10 s. No muevas el telefono.");
            if (quickSheet != null && quickSheet.getVisibility() == View.VISIBLE) toggleQuickSheet();
            infoScroll.setVisibility(View.VISIBLE);
            if (btnShareInfo != null) btnShareInfo.setVisibility(View.VISIBLE);
            engine.probe();
        });
        btnManual.setOnClickListener(v -> toggleQuickSheet());
        btnGrid.setOnClickListener(v -> {
            overlay.setGrid(!overlay.isGrid());
            btnGrid.setText(overlay.isGrid() ? "GRID" : "GRID OFF");
        });
        btnTimer.setOnClickListener(v -> {
            if (timerSec == 0) timerSec = 3;
            else if (timerSec == 3) timerSec = 10;
            else timerSec = 0;
            btnTimer.setText("T " + timerSec + "s");
        });
        btnRaw.setOnClickListener(v -> {
            // guias de aspecto para encuadrar (ciclo)
            float[] opts = {0f, 2.39f, 2.0f, 1.85f, 16f / 9f};
            int idx = 0;
            for (int i = 0; i < opts.length; i++) if (opts[i] == guideAspect) idx = i;
            guideAspect = opts[(idx + 1) % opts.length];
            overlay.setGuideAspect(guideAspect);
            btnRaw.setText(guideAspect == 0f ? "GUAAS"
                    : (guideAspect == 16f / 9f ? "16:9" : String.format(Locale.US, "%.2f:1", guideAspect)));
        });
        btnShoot.setOnClickListener(v -> shoot());
        btnMode.setOnClickListener(v -> {
            if (engine == null) { toast("Camara aun no lista"); return; }
            if (engine.isRecording()) {
                toast("Para antes de cambiar de modo");
                return;
            }
            setVideoMode(!videoMode);
        });
    }

    private void setVideoMode(boolean video) {
        videoMode = video;
        btnMode.setText(video ? "VÍDEO" : "FOTO");
        btnMode.setTextColor(video ? 0xFFFF5252 : 0xFFEDEDED);
        btnShoot.setText(video ? "REC" : "");
        btnShoot.setTextColor(video ? 0xFFB71C1C : 0x00000000);
        btnShoot.setTextSize(video ? 10 : 0);
        btnRaw.setText(guideAspect == 0f ? "GUAAS"
                : (guideAspect == 16f / 9f ? "16:9" : String.format(Locale.US, "%.2f:1", guideAspect)));
        if (btnTimer != null) { btnTimer.setEnabled(!video); btnTimer.setAlpha(video ? 0.4f : 1f); }
        if (video) updateZoomLabel();
        btnTimer.setEnabled(!video);
        btnTimer.setAlpha(video ? 0.4f : 1f);
        if (engine != null) {
            Size vs = engine.getVideoSize();
            if (vs != null) {
                resText.setText("Vídeo: " + vs.getWidth() + "x" + vs.getHeight()
                        + " · " + engine.settings.videoFps + " fps"
                        + " Zoom Atil hasta " + String.format(Locale.US, "%.1fx",
                        Math.max(1f, engine.getSensorWidth() / 1920f)) + " (1080p real)"
                        + " Gyro: " + engine.getGyroName()
                        + " Nivel: " + engine.getLevelName());
            }
        }
        status.setText(video ? "Modo vídeo · " + videoResText() : summaryLine());
        // el interruptor RAW solo vale en FOTO (refreshHud lo refleja)
        refreshHud();
    }

    private String videoResText() {
        if (engine == null) return "";
        Size vs = engine.getVideoSize();
        return vs == null ? "" : vs.getWidth() + "x" + vs.getHeight();
    }

    private String sizeText(Size s) {
        return s == null ? "-" : s.getWidth() + "x" + s.getHeight();
    }

    private ScrollView panelScroll;
    private FrameLayout.LayoutParams panelLp;
    private FrameLayout.LayoutParams sheetLp;
    private int navBottomPx = 0;
    private boolean portraitUi = false;
    // ------------------------------------------------------------------ HUD Blackmagic helpers

    private TextView addHudCell(LinearLayout parent, String tag, String value, android.view.View.OnClickListener onClick) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(6), dp(2), dp(6), dp(2));
        cell.setMinimumWidth(dp(52));
        // el candado va como punto discreto en el lateral izquierdo de la
        // etiqueta (ambar = bloqueado, tenue = libre): el emoji sobre cada
        // celda ensuciaba el HUD sin aportar informacion nueva
        LinearLayout tagRow = new LinearLayout(this);
        tagRow.setOrientation(LinearLayout.HORIZONTAL);
        tagRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lk = new TextView(this);
        lk.setText("\u25CF");
        lk.setTextSize(7);
        lk.setTextColor(0x44FFFFFF);
        lk.setPadding(dp(1), 0, dp(3), 0);
        lk.setContentDescription("Bloquear " + tag);
        lk.setOnClickListener(v -> toggleLock(tag));
        lockIcons.put(tag, lk);
        TextView t = new TextView(this);
        t.setText(tag);
        t.setTextSize(8);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        tagRow.addView(lk);
        tagRow.addView(t);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(12);
        v.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        v.setTextColor(0xFFEDEDED);
        v.setGravity(Gravity.CENTER);
        v.setMaxLines(1);
        cell.addView(tagRow);
        cell.addView(v);
        if (onClick != null) {
            cell.setOnClickListener(onClick);
            cell.setClickable(true);
        }
        parent.addView(cell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return v;
    }

    private Button railBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTextColor(0xFFEDEDED);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x22FFFFFF);
        g.setCornerRadius(dp(10));
        b.setBackground(g);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(44));
        lp.setMargins(0, dp(3), 0, dp(3));
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * 24 -> 30 -> 60 -> 24. Los 60 solo existen en Full HD: al pedirlos se baja
     * de 4K automaticamente, y al volver a 4K los fps bajan a 30.
     */
    private void toggleFpsDirect() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("No se puede cambiar fps grabando"); return; }
        int cur = engine.settings.videoFps;
        boolean can60 = engine.supportsFps(60);
        int f = cur == 24 ? 30 : (cur == 30 ? (can60 ? 60 : 24) : 24);
        engine.settings.videoFps = f;
        if (!can60 && cur == 30) {
            toast("Este sensor no anuncia 60 fps · maximo " + engine.maxFps());
        }
        if (f >= 50 && want4k
                && !engine.sizeSupportsFps(engine.pickVideoSize(true, f, openGate), f)) {
            // este telefono no hace esos fps en 4K (en el A16: 4K es a 30 max)
            want4k = false;
            openGate = false;
            engine.setPreview4x3(false);
            if (timelapse) timelapse = false;
            toast("Sin " + f + " fps en 4K en este telefono: 1080p " + f + " fps");
        } else {
            toast("FPS " + f + (f >= 50 ? " · 1080p" : ""));
        }
        Size s = engine.pickVideoSize(want4k, f, openGate);
        engine.setVideoSize(s);
        if (btnFps != null) btnFps.setText("FPS " + f + " - " + engine.fpsSummary(f));
        refreshVideoTags();
        refreshHud();
    }

    /**
     * Lo que se GRABA de verdad, sacado del tamano que va al grabador (no de
     * las banderas): asi el badge no puede decir 4K mientras graba 1080p.
     */
    private String resTag() {
        Size vs = engine == null ? null : engine.getVideoSize();
        if (vs == null) return "HD";
        int w = vs.getWidth();
        if (w >= 3800) return openGate ? "4K 4:3" : "4K";
        if (w >= 1900) return "1080";
        return w >= 1200 ? "720" : (w + "p");
    }

    /** La que entra al tocar el badge. */
    private String resTagNext() {
        if (timelapse) return "\u2192 4K";
        if (engine != null && engine.settings.videoFps >= 50) return "4K 30";
        if (!want4k) return "4K";
        return openGate ? "HD" : "4K 4:3";
    }

    private String videoResLabel() {
        Size vs = engine == null ? null : engine.getVideoSize();
        return "Vídeo " + resTag() + (vs == null ? "" : " (" + vs.getWidth() + "x" + vs.getHeight() + ")");
    }

    private void setAfMode(int mode) {
        if (engine == null) return;
        engine.settings.afMode = mode;
        engine.apply();
        refreshHud();
        toast("Enfoque: " + engine.afModeLabel());
        if (mode == CameraEngine.AF_MANUAL) openCtl("focus");
        else if ("focus".equals(activeCtl)) closeCtlStrip();
    }

    private void cycleFocusMode() {
        if (engine == null) return;
        setAfMode((engine.settings.afMode + 1) % 4);
    }

    private String slowMoLabel() {
        return engine != null && engine.settings.slowMo720
                ? "Camara lenta 720p120: ON"
                : "Camara lenta 720p120: OFF";
    }

    /** Camara lenta 720p120: un interruptor discreto, solo en Ajustes. */
    private void toggleSlowMo() {
        if (engine == null) return;
        if (engine.isRecording()) {
            toast("Para de grabar para cambiar a camara lenta");
            return;
        }
        engine.settings.slowMo720 = !engine.settings.slowMo720;
        engine.setSlowMoPreview(engine.settings.slowMo720);
        if (btnSlow != null) btnSlow.setText(slowMoLabel());
        toast(engine.settings.slowMo720
                ? "Camara lenta 720p120 lista (se interpreta al 25% en tu editor)"
                : "Camara lenta apagada");
    }

    private String toneCurveLabel() {
        int m = engine == null ? 0 : engine.settings.toneCurveMode;
        if (engine != null && !engine.hasManualPost()) return "Curva de tono: HAL (no soportado)";
        return "Curva de tono: " + (m == 1 ? "Suave" : m == 2 ? "Plana" : "HAL");
    }

    /** HAL -> Suave (rolloff de altas luces) -> Plana (sombras levantadas). */
    private void cycleToneCurve() {
        if (engine == null) return;
        if (!engine.hasManualPost()) {
            toast("Este telefono no acepta curva de tono propia (sin MANUAL_POST_PROCESSING)");
            return;
        }
        engine.settings.toneCurveMode = (engine.settings.toneCurveMode + 1) % 3;
        engine.apply();
        if (btnTonemap != null) btnTonemap.setText(toneCurveLabel());
        int m = engine.settings.toneCurveMode;
        toast(m == 1 ? "Curva suave: altas luces con rolloff"
                : m == 2 ? "Curva plana: sombras levantadas para gradar"
                : "Curva del HAL (Samsung)");
    }

    /** Siguiente lente trasera usable, a su maxima resolucion de video. */
    /** Factor efectivo frente a la principal: "0.5x", "1.0x", "2.0x"... */
    /** Factor efectivo frente a la principal: "0.5x", "1.0x", "2.0x"... */
    private String zoomPresetLabel() {
        if (engine == null) return "1.0x";
        float base = engine.mainEquivFocalMm();
        float eq = engine.equivFocalMm();
        float eff = (base > 0 && eq > 0 ? eq / base : 1f) * engine.settings.zoom;
        if (eff < 0.75f) return "0.5x";
        return String.format(Locale.US, "%.1fx", eff);
    }

    /** Boton del HUD: avanza al siguiente preset 0.5x -> 1.0x -> 2x -> 0.5x. */
    private void cycleZoomPreset() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para de grabar para cambiar el zoom"); return; }
        java.util.List<CameraEngine.LensInfo> lenses = engine.backLenses();
        if (lenses.isEmpty()) { toast("Sin camara trasera utilizable"); return; }
        float base = engine.mainEquivFocalMm();
        String mainId = lenses.get(0).id;
        String ultraId = lenses.get(0).id;
        float minEq = Float.MAX_VALUE;
        for (CameraEngine.LensInfo li : lenses) {
            if (Math.abs(li.equivFocal - base) < 1f) mainId = li.id;
            if (li.equivFocal < minEq) { minEq = li.equivFocal; ultraId = li.id; }
        }
        float eff = (base > 0 ? engine.equivFocalMm() / base : 1f) * engine.settings.zoom;
        if (eff < 0.75f) switchToLensUi(mainId, 1f);
        else if (eff < 1.4f) switchToLensUi(mainId, 2f);
        else switchToLensUi(ultraId, 1f);
    }

    private void cycleLens() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para de grabar para cambiar de lente"); return; }
        if (lensLocked) { toast("Lente bloqueada: suelta el candadito"); return; }
        if (engine.backLensCount() < 2) {
            toast("Este telefono expone una sola camara trasera utilizable");
            return;
        }
        saveSetup();
        fadePreviewForSwitch();
        engine.cycleBackCamera();
        ui.postDelayed(this::afterLensSwitch, 900);
    }

    private void toggleResDirect() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("No se puede cambiar resolución grabando"); return; }
        if (timelapse) { timelapse = false; restorePreTimelapse(); applyScreenBrightness(); } // el badge sale del timelapse al modo anterior
        else if (!want4k) { want4k = true; openGate = false; }        // HD -> 4K 16:9
        else if (!openGate) { openGate = true; }                   // 4K -> 4K open gate
        else { want4k = false; openGate = false; }                 // open gate -> HD
        if (want4k && engine.settings.videoFps >= 50
                && !engine.sizeSupportsFps(engine.pickVideoSize(true, engine.settings.videoFps, openGate), engine.settings.videoFps)) {
            engine.settings.videoFps = 30;
        }
        Size s = engine.pickVideoSize(want4k, engine.settings.videoFps, openGate);
        engine.setVideoSize(s);
        saveSetup();
        // el preview pasa a 4:3 en open gate (se ve lo que se graba) y
        // vuelve a 16:9 al salir; en 4:3 "llenar" recortaria la vista
        engine.setPreview4x3(openGate);
        if (openGate && fillOn) {
            fillOn = false;
            preview.setFillScreen(false);
            getPreferences(MODE_PRIVATE).edit().putBoolean("preview_fill", false).apply();
            if (cbFill != null) cbFill.setChecked(false);
        }
        refreshHud();
        if (status != null) status.setText("Modo vídeo · " + videoResText());
        toast(videoResLabel() + (openGate ? " · open gate 4:3 · preview 4:3" : ""));
    }

    /** Guarda resolucion y fps actuales antes de entrar en timelapse. */
    private void savePreTimelapse() {
        preTl4k = want4k;
        preTlGate = openGate;
        preTlFps = engine.settings.videoFps;
    }

    /** Vuelve exactamente al modo que habia antes del timelapse. */
    private void restorePreTimelapse() {
        want4k = preTl4k;
        openGate = preTlGate;
        engine.settings.videoFps = preTlFps;
    }

    /** Timelapse / tomas largas: fija 1080p y deja elegir 30 o 60 fps. */
    private void setTimelapse(boolean on) {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar de modo"); return; }
        if (on) {
            if (!timelapse) savePreTimelapse();
            timelapse = true;
            want4k = false;
            openGate = false;
            engine.setPreview4x3(false);
            if (engine.settings.videoFps == 24 || engine.settings.videoFps >= 50) {
                engine.settings.videoFps = 30;   // 60 se elige a mano dentro del modo
            }
            refreshVideoTags();
            toast("Timelapse: 1080p · FPS " + engine.settings.videoFps + " · pantalla atenuada");
        } else {
            timelapse = false;
            restorePreTimelapse();
            engine.setPreview4x3(openGate);
            refreshVideoTags();
            toast("Timelapse apagado · vuelve a " + videoResLabel() + " FPS " + engine.settings.videoFps
                    + " · brillo normal");
        }
        applyScreenBrightness();
    }

    /** 30 <-> 60 fps, activando el modo timelapse si hace falta (60 no cabe en 4K). */
    private void cycleTimelapseFps() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar los fps"); return; }
        if (!timelapse) {
            savePreTimelapse();
            timelapse = true;
            want4k = false;
            openGate = false;
            engine.setPreview4x3(false);
        }
        applyScreenBrightness();
        boolean can60 = engine.supportsFps(60);
        if (!can60) {
            engine.settings.videoFps = 30;
            toast("Este sensor no hace 60 fps · se queda en " + engine.maxFps());
        } else {
            engine.settings.videoFps = engine.settings.videoFps >= 50 ? 30 : 60;
        }
        refreshVideoTags();
    }

    private String audioLabel() {
        boolean on = engine != null && engine.settings.recordAudio;
        if (!on) return "Audio: NO · solo vídeo";
        int g = engine.settings.audioGainDb;
        int kbps = engine.settings.audioBitrate / 1000;
        return "Audio: SÍ · AAC " + kbps + "k"
                + (g != 0 ? " · " + (g > 0 ? "+" : "") + g + " dB" : " · sin tocar");
    }

    private String gainLabel() {
        int g = engine == null ? 0 : engine.settings.audioGainDb;
        return g == 0 ? "Ganancia: 0 dB" : "Ganancia: " + (g > 0 ? "+" : "") + g + " dB";
    }

    /**
     * Ganancia que se le mete al audio al guardar. MediaRecorder no deja subir
     * el micro, asi que el MP4 se arregla despues: se reencoda solo el AAC y el
     * video se copia tal cual, sin perder un pixel. Positiva amplifica,
     * negativa baja el nivel (util si el micro satura).
     */
    private void setAudioGain(int g) {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar la ganancia"); return; }
        engine.settings.audioGainDb = g;
        pGain = g;
        if (btnGain != null) btnGain.setText(gainLabel());
        if (btnAudio != null) btnAudio.setText(audioLabel());
        saveSetup();
        refreshAudioMenu();
        refreshMicBar();
        toast(g == 0 ? "Audio sin tocar (0 dB)"
                : "Ganancia " + (g > 0 ? "+" : "") + g + " dB al guardar (solo se reencoda el sonido)");
    }

    /** 0 -> +6 -> +12 -> +18 -> +24 -> 0 (lo usa tambien el monitor WiFi). */
    private void cycleAudioGain() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar la ganancia"); return; }
        int cur = engine.settings.audioGainDb;
        int next = 0;
        int[] cycle = {0, 6, 12, 18, 24};
        for (int i = 0; i < cycle.length; i++) {
            if (cycle[i] == cur) {
                next = cycle[(i + 1) % cycle.length];
                break;
            }
        }
        setAudioGain(next);
    }

    private static final int SRC_CAM = android.media.MediaRecorder.AudioSource.CAMCORDER;
    private static final int SRC_MIC = android.media.MediaRecorder.AudioSource.MIC;
    private static final int SRC_VOICE = android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION;
    private static final int SRC_RAW = android.media.MediaRecorder.AudioSource.UNPROCESSED;

    private static String micSourceLabel(int src) {
        if (src == SRC_CAM) return "Micro: cámara";
        if (src == SRC_MIC) return "Micro: normal";
        if (src == SRC_VOICE) return "Micro: voz";
        if (src == SRC_RAW) return "Micro: plano";
        return "Micro: " + src;
    }

    private String micSourceLabel() {
        return micSourceLabel(engine == null ? SRC_CAM : engine.settings.audioSource);
    }

    private String micSourceShort() {
        int s = engine == null ? SRC_CAM : engine.settings.audioSource;
        if (s == SRC_CAM) return "camara";
        if (s == SRC_MIC) return "normal";
        if (s == SRC_VOICE) return "voz";
        if (s == SRC_RAW) return "plano";
        return "otro";
    }

    /**
     * "Camara" es el micro con el procesado de video del sistema; "plano" no
     * lleva reduccion de ruido ni ganancia automatica, util si el audio va a
     * tratarse a mano. El dispositivo fisico (USB-C, jack, Bluetooth, el del
     * movil) se elige aparte en "MICRÓFONO CONECTADO" (setAudioDevice).
     */
    private void setMicSource(int s) {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar el micro"); return; }
        if (engine.settings.audioSource == s) return;
        engine.settings.audioSource = s;
        pSrc = s;
        if (btnMicSrc != null) btnMicSrc.setText(micSourceLabel());
        saveSetup();
        restartIdleMeter();
        refreshAudioMenu();
        toast(micSourceLabel() + " · prueba con 'Probar micro'");
    }

    private void cycleMicSource() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar el micro"); return; }
        int s = engine.settings.audioSource;
        s = s == SRC_CAM ? SRC_MIC : s == SRC_MIC ? SRC_VOICE : s == SRC_VOICE ? SRC_RAW : SRC_CAM;
        setMicSource(s);
    }

    private void setAudioBitrate(int br) {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar la calidad del audio"); return; }
        engine.settings.audioBitrate = br;
        pAudioBr = br;
        if (btnAudio != null) btnAudio.setText(audioLabel());
        saveSetup();
        refreshAudioMenu();
        toast("Audio AAC " + (br / 1000) + " kbps · 48 kHz estéreo");
    }

    /** true si hay permiso de micro; si no, lo pide y devuelve false. */
    private boolean ensureAudioPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            if (engine != null) engine.setAudioGranted(true);
            return true;
        }
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMS);
        return false;
    }

    /**
     * Ajuste "crudo" para editar en DaVinci: micro sin procesar (UNPROCESSED:
     * sin reduccion de ruido, sin AGC ni cancelacion de eco), 0 dB de ganancia
     * (el audio va tal cual entra) y AAC a 256 kbps / 48 kHz estereo.
     * Es lo mas plano que deja grabar el MediaRecorder de Android (va en AAC;
     * el PCM sin comprimir solo se puede pidiendo un WAV aparte).
     */
    private void applyRawAudio() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar el audio"); return; }
        engine.settings.recordAudio = true;
        pAudio = true;
        engine.settings.audioSource = SRC_RAW;
        pSrc = SRC_RAW;
        engine.settings.audioGainDb = 0;
        pGain = 0;
        engine.settings.audioBitrate = 256_000;
        pAudioBr = 256_000;
        saveSetup();
        boolean perm = ensureAudioPermission();
        refreshHud();
        restartIdleMeter();
        refreshAudioMenu();
        toast(perm ? "Audio crudo: micro plano, 0 dB, AAC 256k 48 kHz"
                   : "Concede el micro para grabar el audio crudo");
    }

    /** 4 segundos de escucha: dice que entrada usa y a que nivel llega. */
    private void testMic() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para probar el micro"); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMS);
            toast("Concede el micro y repite la prueba");
            return;
        }
        // la prueba abre su propio AudioRecord: el medidor de espera se para
        micTestRunning = true;
        stopIdleMeter();
        status.setText("Midiendo micro 4 s...");
        toast("Habla normal 4 segundos: mido el nivel");
        MicTest.run(this, engine.settings.audioSource, engine.settings.audioDeviceId, ui, (dev, peak, rms) -> {
            micDev = dev;
            micPeak = peak;
            micTestRunning = false;
            String db = MicTest.dbfs(peak);
            String hint = peak < 600 ? "casi no llega" : peak < 3000 ? "bajo"
                    : peak > 32000 ? "satura" : "correcto";
            status.setText("Micro " + dev + " · pico " + db + " dB");
            String extra = "";
            if (peak < 3000 && engine.settings.audioGainDb == 0) extra = " · sube la ganancia";
            toast("Micro " + dev + " · pico " + db + " dB (" + hint + ")" + extra);
            refreshMicBar();
        });
    }

    /** Audio del MP4: apagado = archivo puramente de imagen. */
    private void toggleAudio() {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para la grabación para cambiar el audio"); return; }
        engine.settings.recordAudio = !engine.settings.recordAudio;
        // pAudio es lo que se reaplica al volver de una pausa: si no se copia
        // aqui, el audio se apagaba solo despues de grabar
        pAudio = engine.settings.recordAudio;
        if (btnAudio != null) btnAudio.setText(audioLabel());
        saveSetup();
        if (engine.settings.recordAudio && !ensureAudioPermission()) {
            toast("Concede el micro para que el audio se grabe");
            refreshHud();
            refreshAudioMenu();
            refreshMicBar();
            return;
        }
        refreshHud();
        restartIdleMeter();
        refreshAudioMenu();
        toast(engine.settings.recordAudio ? "Audio ON: el MP4 llevará sonido"
                                          : "Audio OFF: MP4 solo de imagen");
    }

    // ------------------------------------------------------------------ monitor WiFi

    /** IP de la red a la que estas conectado (primero la WiFi, luego hotspot/USB). */
    private String localIp() {
        String other = null;
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName();
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (!(a instanceof java.net.Inet4Address) || !a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    if (n != null && n.startsWith("wlan")) return ip;
                    if (other == null) other = ip;
                }
            }
        } catch (Exception ignored) { }
        return other;
    }

    /** Estado que consulta la pagina del monitor (y sus botones). */
    private final MonitorServer.Handler monitorHandler = new MonitorServer.Handler() {
        @Override public String stateJson() { return monitorState(); }
        @Override public String command(String cmd, String value) { return monitorCommand(cmd, value); }
    };

    /** Proporcion ancho/alto de lo que se ve (y se manda al monitor). */
    private float viewAspect() {
        if (preview == null || preview.getHeight() <= 0 || preview.getWidth() <= 0) return 16f / 9f;
        return preview.getWidth() / (float) preview.getHeight();
    }

    private int batteryPct() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return -1;
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) return -1;
        return Math.round(level * 100f / scale);
    }

    private static String guideText(float a) {
        if (a == 0f) return "sin guias";
        if (Math.abs(a - 16f / 9f) < 0.001f) return "16:9";
        return String.format(Locale.US, "%.2f:1", a);
    }

    private String timerText() {
        return timerSec == 0 ? "sin temporizador" : timerSec + " s";
    }

    private String gainText() {
        int g = engine == null ? 0 : engine.settings.audioGainDb;
        return g == 0 ? "no" : "+" + g + " dB";
    }

    /** Escapa un texto para que quepa dentro de una cadena JSON. */
    private static String jsonStr(String v) {
        if (v == null) return "";
        StringBuilder b = new StringBuilder(v.length() + 4);
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            switch (ch) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) ch));
                    else b.append(ch);
            }
        }
        return b.toString();
    }

    /** Todo lo que la pagina del monitor necesita para dibujar su panel. */
    private String monitorState() {
        boolean aud = audioActive();
        String tc = vTimecode == null ? "00:00:00:00" : vTimecode.getText().toString();
        CameraEngine.Settings s = engine == null ? null : engine.settings;
        int isoP = s == null ? 0 : progressFromIso(s.iso);
        int shutP = s == null ? 0 : progressFromExposure(s.exposureNs);
        int evP = s == null ? 0 : Math.max(0, Math.min(evMax - evMin, s.evSteps - evMin));
        int wbP = s == null ? 0 : kelvinProgress(s.kelvin);
        int tintP = s == null ? 100 : Math.round(100 + s.tint * 100f);
        int focusP = s == null ? 0 : progressFromFocus(s.focusDiopters);
        int zoomP = s == null ? 0 : (zoomMax > 1f
                ? Math.round((s.zoom - 1f) / (zoomMax - 1f) * 1000f) : 0);
        String isoTxt = s == null ? "--" : (s.manualAe ? "ISO " + s.iso : "ISO AUTO");
        String shutTxt = s == null ? "--" : (s.manualAe ? CameraEngine.fmtShutter(s.exposureNs) : "AUTO");
        String evTxt = s == null ? "--" : String.format(Locale.US, "%+.1f EV", (evMin + evP) * evStep);
        String wbTxt = s == null ? "--" : (s.manualWb ? s.kelvin + " K" : "AUTO");
        String tintTxt = s == null ? "--" : (s.tint == 0f ? "0" : (s.tint > 0 ? "+" : "") + Math.round(s.tint * 100));
        String focusTxt = s == null ? "--" : CameraEngine.fmtFocus(s.focusDiopters);
        String zoomTxt = s == null ? "--" : String.format(Locale.US, "%.2fx", s.zoom);
        return "{\"rec\":" + recUi
                + ",\"tc\":\"" + jsonStr(tc) + "\""
                + ",\"res\":\"" + (want4k ? "4K" : "HD") + "\""
                + ",\"fps\":" + (s == null ? 0 : s.videoFps)
                + ",\"tl\":" + timelapse
                + ",\"audio\":" + aud
                + ",\"gain\":" + (s == null ? 0 : s.audioGainDb)
                + ",\"gainTxt\":\"" + jsonStr(gainText()) + "\""
                + ",\"src\":\"" + jsonStr(micSourceShort()) + "\""
                + ",\"zebra\":" + zebraOn
                + ",\"peak\":" + peakOn
                + ",\"grid\":" + (overlay != null && overlay.isGrid())
                + ",\"level\":" + levelOn
                + ",\"histo\":" + histoOn
                + ",\"guideTxt\":\"" + jsonStr(guideText(guideAspect)) + "\""
                + ",\"timerTxt\":\"" + jsonStr(timerText()) + "\""
                + ",\"af\":" + (s == null ? 0 : s.afMode)
                + ",\"evMax\":" + Math.max(1, evMax - evMin)
                + ",\"lvl\":" + (aud && engine != null ? engine.getAudioLevel() : -1)
                + ",\"mic\":\"" + jsonStr(micDev) + "\""
                + ",\"micpeak\":" + micPeak
                + ",\"batt\":" + batteryPct()
                + ",\"asp\":" + String.format(Locale.US, "%.4f", viewAspect())
                + ",\"aeL\":" + aeLocked
                + ",\"wbL\":" + wbLocked
                + ",\"pick\":" + wbPickMode
                + ",\"store\":" + storageTarget
                + ",\"storeTxt\":\"" + jsonStr(storageLabel()) + "\""
                + ",\"freeTxt\":\"" + jsonStr(freeTimeText()) + "\""
                + ",\"battTxt\":\"" + jsonStr(battTimeText()) + "\""
                + ",\"blkTxt\":\"" + jsonStr(blockLabel()) + "\""
                + ",\"p\":{\"iso\":" + isoP + ",\"shut\":" + shutP + ",\"ev\":" + evP
                + ",\"wb\":" + wbP + ",\"tint\":" + tintP + ",\"focus\":" + focusP
                + ",\"zoom\":" + zoomP + "}"
                + ",\"t\":{\"iso\":\"" + jsonStr(isoTxt) + "\",\"shut\":\"" + jsonStr(shutTxt)
                + "\",\"ev\":\"" + jsonStr(evTxt) + "\",\"wb\":\"" + jsonStr(wbTxt)
                + "\",\"tint\":\"" + jsonStr(tintTxt) + "\",\"focus\":\"" + jsonStr(focusTxt)
                + "\",\"zoom\":\"" + jsonStr(zoomTxt) + "\"}"
                + "}";
    }

    /**
     * Botones del monitor externo. Se ejecutan en el hilo de la interfaz y la
     * respuesta ya trae el estado nuevo, asi el mando no parpadea.
     */
    private static int intArg(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    private String monitorCommand(String cmd, String value) {
        if (engine == null) return "{}";
        final String c = cmd == null ? "" : cmd;
        final int ip = intArg(value == null ? "" : value, -1);
        ui.post(() -> {
            try {
                CameraEngine.Settings s = engine.settings;
                switch (c) {
                    case "rec": shoot(); break;
                    case "foto": engine.capture(); break;
                    case "res": toggleResDirect(); break;
                    case "lens": cycleLens(); break;
                    case "slow": toggleSlowMo(); break;
                    case "videos": showVideos(); break;
                    case "mode": if (btnMode != null) btnMode.performClick(); break;
                    case "raw": if (cbRaw != null && cbRaw.isEnabled()) cbRaw.performClick(); break;
                    case "tonemap": cycleToneCurve(); break;
                    case "fps": toggleFpsDirect(); break;
                    case "tl": setTimelapse(!timelapse); break;
                    case "audio": toggleAudio(); break;
                    case "gain": cycleAudioGain(); break;
                    case "src": cycleMicSource(); break;
                    case "store": toggleStorage(); break;
                    case "block": cycleBlock(); break;
                    case "guide": if (btnRaw != null) btnRaw.performClick(); break;
                    case "timer": if (btnTimer != null) btnTimer.performClick(); break;
                    case "zebra":
                        zebraOn = !zebraOn;
                        if (!zebraOn) overlay.setZebraMask(null);
                        startAnalyzer();
                        refreshHud();
                        break;
                    case "peak":
                        peakOn = !peakOn;
                        if (!peakOn) overlay.setPeakMask(null);
                        startAnalyzer();
                        refreshHud();
                        break;
                    case "grid": if (btnGrid != null) btnGrid.performClick(); break;
                    case "level":
                        levelOn = !levelOn;
                        overlay.setLevelEnabled(levelOn);
            updateGyroLevelRegistration();
                        refreshHud();
                        break;
                    case "histo":
                        histoOn = !histoOn;
                        if (!histoOn) overlay.setHistogram(null);
                        startAnalyzer();
                        refreshHud();
                        break;
                    case "iso":
                        if (ip < 0) break;
                        s.iso = isoFromProgress(ip);
                        s.manualAe = true;
                        aeLocked = true;
                        if (cbAe != null) cbAe.setChecked(true);
                        engine.apply();
                        refreshHud();
                        break;
                    case "shut":
                        if (ip < 0) break;
                        s.exposureNs = exposureFromProgress(ip);
                        s.manualAe = true;
                        aeLocked = true;
                        if (cbAe != null) cbAe.setChecked(true);
                        engine.apply();
                        refreshHud();
                        break;
                    case "ev":
                        if (ip < 0) break;
                        s.evSteps = evMin + ip;
                        engine.apply();
                        refreshHud();
                        break;
                    case "wb":
                        if (ip < 0) break;
                        s.kelvin = kelvinFromProgress(ip);
                        s.manualWb = true;
                        s.useLockedGains = false;
                        wbLocked = false;
                        clearLookPip();
                        engine.apply();
                        refreshHud();
                        break;
                    case "tint":
                        if (ip < 0) break;
                        s.tint = (ip - 100) / 100f;
                        s.manualWb = true;
                        s.useLockedGains = false;
                        wbLocked = false;
                        clearLookPip();
                        engine.apply();
                        refreshHud();
                        break;
                    case "focus":
                        if (ip < 0) break;
                        s.focusDiopters = focusFromProgress(ip);
                        s.afMode = CameraEngine.AF_MANUAL;
                        engine.apply();
                        refreshHud();
                        break;
                    case "afmode":
                        if (ip >= 0 && ip <= 2) setAfMode(ip);
                        break;
                    case "zoom":
                        if (ip < 0) break;
                        engine.setZoomLive(1f + (zoomMax - 1f) * ip / 1000f);
                        updateZoomLabel();
                        refreshHud();
                        break;
                    case "tap": {
                        // toque en la imagen del monitor: x,y normalizados 0..1
                        String[] xy = value == null ? new String[0] : value.split(",");
                        if (xy.length < 2) break;
                        float tx = Math.max(0f, Math.min(1f, Float.parseFloat(xy[0].trim())));
                        float ty = Math.max(0f, Math.min(1f, Float.parseFloat(xy[1].trim())));
                        overlay.showFocus(tx * overlay.getWidth(), ty * overlay.getHeight());
                        if (wbPickMode) {
                            wbPickMode = false;
                            sampleWhiteBalance(tx, ty);
                        } else {
                            engine.tapFocus(tx, ty);
                        }
                        break;
                    }
                    case "wbpick":
                        wbPickMode = !wbPickMode;
                        toast(wbPickMode ? "Cuentagotas: toca una zona blanca o gris"
                                : "Cuentagotas cancelado");
                        break;
                    case "af": engine.tapFocus(0.5f, 0.5f); break;
                    case "mic": testMic(); break;
                    case "wblock": {
                        boolean ok = engine.lockWhiteBalance();
                        wbLocked = ok;
                        refreshHud();
                        toast(ok ? "WB fijado" : "El HAL no dio blancos");
                        break;
                    }
                    case "aelock": {
                        boolean ok = engine.lockExposure();
                        aeLocked = ok;
                        refreshHud();
                        toast(ok ? "Exposicion fijada" : "El HAL no dejo fijar la exposicion");
                        break;
                    }
                    case "aeauto":
                        engine.unlockExposure();
                        aeLocked = false;
                        s.manualAe = false;
                        if (cbAe != null) cbAe.setChecked(false);
                        engine.apply();
                        refreshHud();
                        toast("Exposicion automatica");
                        break;
                    case "wbauto":
                        engine.unlockWhiteBalance();
                        wbLocked = false;
                        s.manualWb = false;
                        s.useLockedGains = false;
                        clearLookPip();
                        engine.apply();
                        refreshHud();
                        toast("Balance de blancos automatico");
                        break;
                    case "rechud": resetHud(); break;
                    default: break;
                }
                saveSetup();
            } catch (Exception e) {
                status.setText("Monitor: " + e.getMessage());
            }
        });
        return monitorState();
    }

    private void toggleMonitor() {
        if (monitor == null) monitor = new MonitorServer();
        monitor.setHandler(monitorHandler);
        if (monitor.isRunning()) {
            monitor.stop();
            monVideo.stop();
            ui.removeCallbacks(monitorTick);
            if (btnMonitor != null) btnMonitor.setText("Monitor WiFi: OFF");
            if (vMonitorUrl != null) vMonitorUrl.setVisibility(View.GONE);
            toast("Monitor apagado");
            return;
        }
        monVideo.stop();
        monitor.setVideo(monVideo);
        if (!monitor.start()) {
            toast("No pude abrir el puerto " + MonitorServer.PORT);
            return;
        }
        String ip = localIp();
        if (btnMonitor != null) btnMonitor.setText("Monitor WiFi: ON");
        if (vMonitorUrl != null) {
            vMonitorUrl.setText(ip == null
                    ? "Monitor: sin red. Conecta el movil a una WiFi o enciende el punto de acceso."
                    : "http://" + ip + ":" + MonitorServer.PORT
                      + "  (o /stream en VLC)");
            vMonitorUrl.setVisibility(View.VISIBLE);
        }
        toast(ip == null ? "Monitor ON · falta WiFi"
                : "Monitor ON · abre http://" + ip + ":" + MonitorServer.PORT);
        ui.post(monitorTick);
    }

    /**
     * Motor del monitor: saca cuadros del preview para el servidor.
     *
     * - Si hay alguien viendo /video: preview limpio (sin overlay) hacia el
     *   codificador H.264 a 20 fps, con el lado largo a 960. Antes iban fotos
     *   JPEG del tamano de la pantalla (1080x2400) que no entraban por WiFi.
     * - Si solo hay alguien en /stream (VLC u otro): fotos JPEG con el overlay
     *   encima, igual que antes.
     * Sin nadie mirando no se saca nada.
     */
    private static final int MON_LONG = 960;   // lado largo del video del monitor
    private static final int MON_Q = 62;       // calidad del JPEG de respaldo
    private static final int MON_FPS = 20;
    private static final int MON_BPS = 2_000_000;
    private long lastVideoTry = 0;
    // el JPEG o el YUV salen en un hilo aparte: hacerlo en el hilo de la
    // interfaz dejaba el monitor a 7 fps y hacia tirones en el preview
    private final java.util.concurrent.ExecutorService monIo =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean monBusy = false;

    /** Redondea al multiplo de 16 mas cercano (lo piden muchos codificadores). */
    private static int align16(int v) {
        return Math.max(16, ((v + 8) / 16) * 16);
    }

    private final Runnable monitorTick = new Runnable() {
        @Override
        public void run() {
            if (monitor == null || !monitor.isRunning() || preview == null) return;
            MonitorVideo mv = monVideo;
            boolean wantVideo = mv.wantsFrames();
            long now = System.currentTimeMillis();
            long gap = wantVideo ? 1000 / MON_FPS - 5 : 66;  // 20 fps video / 15 fps JPEG
            if ((wantVideo || monitor.clients() > 0) && !monBusy && now - lastMonMs >= gap) {
                lastMonMs = now;
                try {
                    int vw = Math.max(1, preview.getWidth());
                    int vh = Math.max(1, preview.getHeight());
                    int w, h;
                    if (vw >= vh) {
                        w = MON_LONG;
                        h = Math.max(2, Math.round(MON_LONG * (float) vh / vw));
                    } else {
                        h = MON_LONG;
                        w = Math.max(2, Math.round(MON_LONG * (float) vw / vh));
                    }
                    if (wantVideo) {
                        w = align16(w);
                        h = align16(h);
                        if (mv.isRunning() && (mv.width() != w || mv.height() != h)) {
                            // giro del movil o cambio de forma del preview: se
                            // reinicia el codificador y los espectadores reconectan
                            if (!mv.start(w, h, MON_FPS, MON_BPS)) {
                                ui.postDelayed(this, 30);
                                return;
                            }
                        } else if (!mv.isRunning()) {
                            if (now - lastVideoTry < 2000) {
                                ui.postDelayed(this, 30);
                                return;
                            }
                            lastVideoTry = now;
                            if (!mv.start(w, h, MON_FPS, MON_BPS)) {
                                ui.postDelayed(this, 30);
                                return;
                            }
                        }
                        Bitmap bm = preview.getViewBitmap(w, h, w);
                        if (bm != null) {
                            monBusy = true;
                            final Bitmap frame = bm;
                            monIo.execute(() -> {
                                try {
                                    mv.encode(frame);
                                } catch (Exception ignored) {
                                } finally {
                                    frame.recycle();
                                    monBusy = false;
                                }
                            });
                        }
                    } else {
                        // JPEG para /stream: el overlay (cebras, peaking, rejilla,
                        // nivel, histograma) va encima, como en la pantalla
                        Bitmap bm = preview.getViewBitmap(w, h, w);
                        if (bm != null) {
                            try {
                                int vw2 = Math.max(1, preview.getWidth());
                                int vh2 = Math.max(1, preview.getHeight());
                                Canvas oc = new Canvas(bm);
                                oc.scale(w / (float) vw2, h / (float) vh2);
                                overlay.draw(oc);
                            } catch (Exception ignored) { }
                            monBusy = true;
                            final Bitmap frame = bm;
                            monIo.execute(() -> {
                                try {
                                    java.io.ByteArrayOutputStream bos =
                                            new java.io.ByteArrayOutputStream(150000);
                                    frame.compress(Bitmap.CompressFormat.JPEG, MON_Q, bos);
                                    monitor.push(bos.toByteArray());
                                } catch (Exception ignored) {
                                } finally {
                                    frame.recycle();
                                    monBusy = false;
                                }
                            });
                        }
                    }
                } catch (Exception ignored) { }
            }
            ui.postDelayed(this, 25);
        }
    };

    /** Audio que entra de verdad en el MP4: pista activada y micro concedido. */
    private boolean audioActive() {
        return engine != null && engine.settings.recordAudio
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** ---- Barra de micro del HUD (sustituye al rotulo CamFerL) ---- */

    private void ensureMeter() {
        if (micMeterThread != null) return;
        micMeterThread = new MicMeter(this, ui, new MicMeter.Listener() {
            @Override public void onLevel(int level, String device) {
                micMeterLevel = level;
                if (device != null && !device.isEmpty()) micMeterDev = device;
                if (engine == null || recUi || engine.isRecording()) return;
                if (micMeter != null) micMeter.setAudioLevel(level, micMeterDev);
                refreshAudioInfo();
            }

            @Override public void onUnavailable(String reason) {
                if (engine == null || recUi || engine.isRecording()) return;
                if (engine.settings.recordAudio && micMeter != null) {
                    micMeter.setNoAudio(reason == null ? "SIN MIC" : reason);
                }
                refreshAudioInfo();
            }
        });
    }

    private void startIdleMeter() {
        if (micTestRunning || engine == null) return;
        ensureMeter();
        if (micMeterThread.isRunning()) return;
        micMeterLevel = 0;
        int devId = engine.settings.audioDeviceId;
        micMeterDev = devId >= 0 ? AudioInputs.name(this, devId) : "";
        micMeterThread.start(engine.settings.audioSource, devId);
    }

    private void stopIdleMeter() {
        if (micMeterThread != null) micMeterThread.stop();
    }

    private void restartIdleMeter() {
        stopIdleMeter();
        refreshMicBar();
    }

    /**
     * Barra del HUD: nivel del micro en vivo (en espera o grabando) o rojo
     * "SIN AUDIO" si el audio esta apagado o se graba sin pista de sonido.
     */
    private void refreshMicBar() {
        if (micMeter == null || engine == null) return;
        boolean rec = recUi || engine.isRecording();
        boolean want = engine.settings.recordAudio;
        boolean perm = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        if (!want) {
            if (!rec) stopIdleMeter();
            micMeter.setNoAudio("SIN AUDIO");
        } else if (!perm) {
            if (!rec) stopIdleMeter();
            micMeter.setNoAudio("SIN MIC");
        } else if (rec) {
            micMeter.setAudioLevel(engine.getAudioLevel(), micMeterDev);
        } else if (!micTestRunning) {
            startIdleMeter();
            micMeter.setAudioLevel(micMeterLevel, micMeterDev);
        }
        refreshAudioInfo();
    }

    /** Linea de estado del menu de audio (entrada, nivel y formato). */
    private void refreshAudioInfo() {
        if (vAudioInfo == null || engine == null) return;
        boolean want = engine.settings.recordAudio;
        boolean perm = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        String line;
        if (!want) {
            line = "Audio apagado: el MP4 sale sin pista de sonido";
        } else if (!perm) {
            line = "Falta permiso de micrófono: toca el botón de audio";
        } else {
            boolean rec = recUi || engine.isRecording();
            int lvl = rec ? engine.getAudioLevel() : micMeterLevel;
            String dev = (micMeterDev == null || micMeterDev.isEmpty())
                    ? "midiendo..." : micMeterDev;
            line = (rec ? "Grabando · " : "") + dev + " · " + MicTest.dbfs(lvl) + " dB";
        }
        int g = engine.settings.audioGainDb;
        String extra = "AAC " + (engine.settings.audioBitrate / 1000) + " kbps · 48 kHz estéreo · "
                + (g == 0 ? "sin ganancia (tal cual)"
                          : "ganancia " + (g > 0 ? "+" : "") + g + " dB al guardar");
        vAudioInfo.setText(line + "\n" + extra);
    }

    /** Nivel del grabador cada 90 ms: la barra del micro se mueve suave. */
    private final Runnable micRecTick = new Runnable() {
        @Override public void run() {
            if (!recUi || engine == null) return;
            if (micMeter != null) {
                if (audioActive()) micMeter.setAudioLevel(engine.getAudioLevel(), micMeterDev);
                else micMeter.setNoAudio("SIN AUDIO");
            }
            refreshAudioInfo();
            ui.postDelayed(this, 90);
        }
    };

    /** ---- Menu de audio (se abre tocando la barra del micro) ---- */

    private void buildAudioMenu() {
        // En una ventana propia (PopupWindow): sale justo debajo del HUD, se
        // cierra al tocar fuera o con Atras y nunca tapa la barra superior.
        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setClipChildren(true);
        sc.setClipToPadding(true);
        GradientDrawable qbg = new GradientDrawable();
        qbg.setColor(0xFF0E0E0E);
        qbg.setCornerRadius(dp(16));
        qbg.setStroke(dp(1), 0x55FFFFFF);
        sc.setBackground(qbg);
        sc.setClipToOutline(true);
        sc.setPadding(dp(10), dp(8), dp(10), dp(8));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText("AUDIO · MICRÓFONO");
        t.setTextColor(ACCENT);
        t.setTextSize(12);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(dp(4), 0, 0, dp(2));
        box.addView(t);

        vAudioInfo = new TextView(this);
        vAudioInfo.setTextColor(0xFFB0BEC5);
        vAudioInfo.setTextSize(10);
        vAudioInfo.setPadding(dp(4), 0, 0, dp(6));
        box.addView(vAudioInfo);

        btnAudio = miniWide(audioLabel());
        btnAudio.setOnClickListener(v -> toggleAudio());
        box.addView(btnAudio);

        box.addView(qHeader("MICRÓFONO CONECTADO (ENTRADA)"));
        devRow = new LinearLayout(this);
        devRow.setOrientation(LinearLayout.VERTICAL);
        box.addView(devRow);
        vDevHint = qHint("");
        box.addView(vDevHint);

        box.addView(qHeader("PROCESADO DEL AUDIO"));
        btnSrcCam = qBtn("Cámara", v -> setMicSource(SRC_CAM));
        btnSrcMic = qBtn("Normal", v -> setMicSource(SRC_MIC));
        btnSrcVoice = qBtn("Voz", v -> setMicSource(SRC_VOICE));
        btnSrcRaw = qBtn("Plano", v -> setMicSource(SRC_RAW));
        srcBtns = new Button[]{btnSrcCam, btnSrcMic, btnSrcVoice, btnSrcRaw};
        box.addView(qRow(btnSrcCam, btnSrcMic));
        box.addView(qRow(btnSrcVoice, btnSrcRaw));
        box.addView(qHint("Cámara/Normal/Voz llevan el procesado del móvil. «Plano» (UNPROCESSED) no lleva reducción de ruido ni ganancia automática."));

        box.addView(qHeader("AMPLIFICADOR · GANANCIA EN dB AL GUARDAR"));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout gr = new LinearLayout(this);
        gr.setOrientation(LinearLayout.HORIZONTAL);
        gainBtns = new Button[AUDIO_GAIN_VALS.length];
        for (int i = 0; i < AUDIO_GAIN_VALS.length; i++) {
            final int g = AUDIO_GAIN_VALS[i];
            String lab = g > 0 ? "+" + g : String.valueOf(g);
            Button b = qBtn(lab, v -> setAudioGain(g));
            gainBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            gr.addView(b, lp);
        }
        hs.addView(gr);
        box.addView(hs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(qHint("Positiva sube el volumen; negativa lo baja si el micro satura. Se aplica al MP4 al guardar sin tocar el vídeo."));

        box.addView(qHeader("CALIDAD DE LA PISTA"));
        btnBr128 = qBtn("AAC 128k", v -> setAudioBitrate(AUDIO_BR_VALS[0]));
        btnBr192 = qBtn("AAC 192k", v -> setAudioBitrate(AUDIO_BR_VALS[1]));
        btnBr256 = qBtn("AAC 256k", v -> setAudioBitrate(AUDIO_BR_VALS[2]));
        brBtns = new Button[]{btnBr128, btnBr192, btnBr256};
        LinearLayout brRow = new LinearLayout(this);
        brRow.setOrientation(LinearLayout.HORIZONTAL);
        for (Button b : brBtns) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            brRow.addView(b, lp);
        }
        box.addView(brRow);

        btnRawAudio = miniWide("Audio crudo para DaVinci");
        btnRawAudio.setOnClickListener(v -> applyRawAudio());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        rlp.setMargins(dp(2), dp(6), dp(2), dp(2));
        box.addView(btnRawAudio, rlp);
        box.addView(qHint("Crudo = micro plano + 0 dB + AAC 256k 48 kHz estéreo. Es lo más plano que graba Android dentro del MP4; el vídeo sigue intacto."));

        box.addView(qRow(qBtn("Probar micro", v -> testMic()),
                qBtn("Cerrar", v -> hideAudioMenu())));

        sc.addView(box);
        audioMenu = sc;
        audioPopup = new android.widget.PopupWindow(sc, dp(320), dp(400), true);
        audioPopup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        audioPopup.setOutsideTouchable(true);
    }

    /** Texto pequeno de ayuda dentro del menu de audio. */
    private TextView qHint(String text) {
        TextView h = new TextView(this);
        h.setText(text);
        h.setTextColor(0xFF9E9E9E);
        h.setTextSize(10);
        h.setPadding(dp(4), dp(0), dp(4), dp(4));
        return h;
    }

    private void markChip(Button b, boolean active) {
        if (b == null) return;
        b.setTextColor(active ? ACCENT : 0xFFEDEDED);
        b.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD
                : android.graphics.Typeface.DEFAULT);
    }

    private void refreshAudioMenu() {
        if (engine == null) return;
        rebuildDeviceRows();
        if (btnAudio != null) btnAudio.setText(audioLabel());
        if (btnGain != null) btnGain.setText(gainLabel());
        if (btnMicSrc != null) btnMicSrc.setText(micSourceLabel());
        int src = engine.settings.audioSource;
        if (srcBtns != null) {
            markChip(srcBtns[0], src == SRC_CAM);
            markChip(srcBtns[1], src == SRC_MIC);
            markChip(srcBtns[2], src == SRC_VOICE);
            markChip(srcBtns[3], src == SRC_RAW);
        }
        if (gainBtns != null) {
            for (int i = 0; i < gainBtns.length; i++) {
                markChip(gainBtns[i], engine.settings.audioGainDb == AUDIO_GAIN_VALS[i]);
            }
        }
        if (brBtns != null) {
            for (int i = 0; i < brBtns.length; i++) {
                markChip(brBtns[i], engine.settings.audioBitrate == AUDIO_BR_VALS[i]);
            }
        }
        refreshAudioInfo();
    }

    private void hideAudioMenu() {
        if (audioPopup != null && audioPopup.isShowing()) {
            try { audioPopup.dismiss(); } catch (Exception ignored) { }
        }
    }

    private void toggleAudioMenu() {
        if (audioPopup == null || audioMenu == null) return;
        if (audioPopup.isShowing()) {
            hideAudioMenu();
            return;
        }
        if (quickSheet != null && quickSheet.getVisibility() == View.VISIBLE) toggleQuickSheet();
        if (infoScroll != null && infoScroll.getVisibility() == View.VISIBLE) {
            infoScroll.setVisibility(View.GONE);
        }
        refreshAudioMenu();
        int availW = rootView == null ? dp(320) : rootView.getWidth();
        int availH = rootView == null ? dp(800) : rootView.getHeight();
        int w = Math.min(dp(320), Math.max(dp(200), availW - dp(16)));
        int top = (hudTop != null && hudTop.getHeight() > 0 ? hudTop.getHeight() : dp(56)) + dp(6);
        int h = Math.max(dp(180), availH - top - dp(10));
        boolean portraitNow = preview != null && preview.getHeight() > preview.getWidth();
        int right = portraitNow ? dp(8) : dp(76);
        int x = Math.max(0, availW - right - w);
        audioPopup.setWidth(w);
        audioPopup.setHeight(h);
        audioMenu.scrollTo(0, 0);
        try {
            audioPopup.showAtLocation(rootView, Gravity.TOP | Gravity.START, x, top);
        } catch (Exception e) {
            toast("No pude abrir el menú de audio");
        }
    }

    /** ---- Microfono conectado (USB-C, jack, Bluetooth, el del movil) ---- */

    private void registerInputCallback() {
        if (devCallbackOn) return;
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) {
                am.registerAudioDeviceCallback(devCallback, ui);
                devCallbackOn = true;
            }
        } catch (Exception ignored) { }
    }

    private void unregisterInputCallback() {
        if (!devCallbackOn) return;
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) am.unregisterAudioDeviceCallback(devCallback);
        } catch (Exception ignored) { }
        devCallbackOn = false;
    }

    /** Se enchufo o quito un micro: refresca la lista y suelta el que ya no esta. */
    private void onInputsChanged() {
        if (engine == null) return;
        if (engine.settings.audioDeviceId >= 0
                && AudioInputs.findById(this, engine.settings.audioDeviceId) == null) {
            engine.settings.audioDeviceId = -1;
            pAudioDev = -1;
            saveSetup();
            restartIdleMeter();
            toast("Micrófono desconectado: uso la entrada automática");
        }
        refreshAudioMenu();
        refreshMicBar();
    }

    private void addDevButton(LinearLayout parent, String text, boolean active, int id) {
        Button b = qBtn(text, v -> setAudioDevice(id));
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        markChip(b, active);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        parent.addView(b, lp);
    }

    /** Lista de entradas en el menu de audio: Automatico, micro del movil y externos. */
    private void rebuildDeviceRows() {
        if (devRow == null || engine == null) return;
        java.util.List<AudioInputs.Input> devs = AudioInputs.list(this);
        int sel = engine.settings.audioDeviceId;
        StringBuilder sig = new StringBuilder();
        sig.append(sel);
        for (AudioInputs.Input d : devs) sig.append('|').append(d.id).append(',').append(d.name);
        String sg = sig.toString();
        if (sg.equals(devSig)) return;
        devSig = sg;
        devRow.removeAllViews();
        addDevButton(devRow, "Automático (lo elige el móvil)", sel < 0, -1);
        boolean anyExt = false;
        for (AudioInputs.Input d : devs) {
            addDevButton(devRow, d.name + (sel == d.id ? "  · elegido" : ""), sel == d.id, d.id);
            if (d.external) anyExt = true;
        }
        if (vDevHint != null) {
            vDevHint.setText(anyExt
                    ? "Elige por dónde entra el sonido. Un micro USB-C suele salir solo; aquí lo fijas aunque haya otro conectado."
                    : "No hay micro externo conectado. Enchufa un micro USB-C (o jack/Bluetooth) y aparecerá aquí para elegirlo.");
        }
    }

    private void setAudioDevice(int id) {
        if (engine == null) return;
        if (isRecordingUiLocked()) {
            toast("Para la grabación para cambiar el micrófono");
            return;
        }
        if (id >= 0 && AudioInputs.findById(this, id) == null) id = -1;
        if (engine.settings.audioDeviceId == id) return;
        engine.settings.audioDeviceId = id;
        pAudioDev = id;
        saveSetup();
        restartIdleMeter();
        refreshAudioMenu();
        toast(id < 0 ? "Micrófono: automático (lo elige el móvil)"
                     : "Micrófono: " + AudioInputs.name(this, id));
    }

    /** true si hay una grabacion en curso (para no cambiar el micro a mitad). */
    private boolean isRecordingUiLocked() {
        return engine != null && (engine.isRecording() || recUi);
    }

    /** Bateria y temperatura de la bateria en el HUD (sin permisos). */
    private void updateBattery() {
        if (vBat == null) return;
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) { vBat.setText("--"); return; }
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        float t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        if (level < 0 || scale <= 0) { vBat.setText("--"); return; }
        int pct = Math.round(level * 100f / scale);
        vBat.setText(pct + "% " + String.format(Locale.US, "%.0f", t) + "\u00b0C");
        int color = 0xFFEDEDED;
        if (pct <= 15 || t >= 43f) color = 0xFFFF5252;
        else if (t >= 40f) color = 0xFFFFC107;
        vBat.setTextColor(color);
    }

    private String batteryReport() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return "Sin datos de bateria";
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        float t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
        return "Bateria " + pct + "% · " + String.format(Locale.US, "%.1f", t) + "\u00b0C";
    }

    /** Bytes libres donde se guardarian los videos (0 interno, 1 SD). */
    private long freeBytes(int target) {
        try {
            java.io.File[] dirs = getExternalFilesDirs(null);
            java.io.File d = (target == 1 && dirs.length > 1 && dirs[1] != null) ? dirs[1] : dirs[0];
            return new android.os.StatFs(d.getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    private String durText(long secs) {
        if (secs <= 0) return "--";
        long h = secs / 3600, m = (secs % 3600) / 60;
        if (h > 0) return h + " h " + m + " min";
        return Math.max(1, m) + " min";
    }

    /** Texto del boton: donde se guarda, espacio libre y tiempo approx al bitrate actual. */
    private String storageLabel() {
        if (engine == null) return "Guardar en: --";
        String s = "Guardar en: " + (storageTarget == 1 ? "SD" : "Interno");
        long free = freeBytes(storageTarget);
        Size vs = engine.getVideoSize();
        if (free > 0 && vs != null) {
            int bitrate = engine.videoBitrateFor(vs, engine.settings.videoFps);
            long usable = Math.max(0, free - 500_000_000L);   // 0,5 GB de margen
            long secs = usable * 8 / Math.max(1, bitrate);
            s += " · " + String.format(Locale.US, "%.0f GB", free / 1e9) + " · ~" + durText(secs);
        }
        return s;
    }

    private String blockLabel() {
        return blockMinutes <= 0 ? "Bloques: OFF" : "Bloques: " + blockMinutes + " min";
    }

    private void cycleBlock() {
        int[] opts = {10, 30, 0, 1, 5};
        int next = opts[0];
        for (int i = 0; i < opts.length; i++) {
            if (opts[i] == blockMinutes) next = opts[(i + 1) % opts.length];
        }
        blockMinutes = next;
        if (engine != null) engine.settings.blockMinutes = blockMinutes;
        if (btnBlock != null) btnBlock.setText(blockLabel());
        saveSetup();
        toast(blockMinutes <= 0 ? "Sin bloques: un archivo por grabacion"
                : "Bloque cada " + blockMinutes + " min");
    }

    private void beep(int type) {
        try {
            if (beeper == null) beeper = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 85);
            beeper.startTone(type, 160);
        } catch (Exception ignored) { }
    }

    /** Tiempo de grabacion que cabe en el destino actual (ya descuenta el temporal). */
    private String freeTimeText() {
        if (engine == null) return "--";
        long free = engine.freeBytesTarget();
        Size vs = engine.getVideoSize();
        if (free <= 0 || vs == null) return "--";
        long margin = Math.max(1_000_000_000L, engine.tempSize() + 300_000_000L);
        long usable = Math.max(0, free - margin);
        long bitrate = engine.videoBitrateFor(vs, engine.settings.videoFps);
        return durText(usable * 8 / Math.max(1, bitrate));
    }

    /** Tiempo de bateria estimado con el gasto medido grabando. */
    private String battTimeText() {
        if (battRatePctMin <= 0.05f) return "--";
        return durText((long) ((batteryPct() - 5) * 60 / battRatePctMin));
    }

    /** Corta la grabacion actual y la retoma en otra parte (cambio de destino opcional). */
    private void requestSplit(boolean switchTarget) {
        if (engine == null || !engine.isRecording() || splitContinue) return;
        if (nextPart == 0) nextPart = 1;          // esta grabacion pasa a ser la parte 1
        engine.chainPart = nextPart;
        splitContinue = true;
        if (switchTarget) {
            storageTarget = storageTarget == 0 ? 1 : 0;
            engine.settings.storageTarget = storageTarget;
            updateStorageButtons();
        }
        nextPart++;
        if (switchTarget) {
            beepLoud();
            toast("Sin espacio: corte y sigue en "
                    + (storageTarget == 1 ? "SD" : "memoria interna") + " \u00b7 parte " + nextPart);
        } else {
            beep(android.media.ToneGenerator.TONE_PROP_BEEP2);
            toast("Corte \u00b7 sigue en " + (storageTarget == 1 ? "SD" : "interna")
                    + " \u00b7 parte " + nextPart);
        }
        engine.stopRecording();
    }

    private String fmtGB(long bytes) {
        return bytes < 0 ? "-- GB" : String.format(Locale.US, "%.0f GB", bytes / 1e9);
    }

    private void updateStorageButtons() {
        if (btnStore != null) {
            boolean act = storageTarget == 0;
            btnStore.setText("Interno \u00b7 " + fmtGB(engine == null ? -1 : engine.freeBytesInternal()));
            btnStore.setTextColor(act ? ACCENT : 0xFFEDEDED);
            btnStore.setTypeface(act ? android.graphics.Typeface.DEFAULT_BOLD
                    : android.graphics.Typeface.DEFAULT);
        }
        if (btnStoreSd != null) {
            long free = engine == null ? -1 : engine.sdFreeBytes();
            btnStoreSd.setVisibility(free < 0 ? View.GONE : View.VISIBLE);
            btnStoreSd.setText("SD \u00b7 " + fmtGB(free));
            boolean act = storageTarget == 1;
            btnStoreSd.setTextColor(act ? ACCENT : 0xFFEDEDED);
            btnStoreSd.setTypeface(act ? android.graphics.Typeface.DEFAULT_BOLD
                    : android.graphics.Typeface.DEFAULT);
        }
    }

    private void setStorageTarget(int t) {
        if (engine == null) return;
        if (engine.isRecording()) {
            toast("Para de grabar para cambiar el destino");
            return;
        }
        if (t == 1 && engine.sdVolumeName() == null) {
            toast("No hay tarjeta SD montada");
            return;
        }
        storageTarget = t;
        engine.settings.storageTarget = t;
        saveSetup();
        updateStorageButtons();
        toast(t == 1 ? "Videos a la tarjeta SD" : "Videos a la memoria interna");
    }

    private void toggleStorage() {
        setStorageTarget(storageTarget == 0 ? 1 : 0);
    }

    /** Pitido fuerte de cambio de almacenamiento (no pasa desapercibido). */
    private void beepLoud() {
        try {
            android.media.ToneGenerator tg = new android.media.ToneGenerator(
                    android.media.AudioManager.STREAM_ALARM, 100);
            tg.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 500);
            ui.postDelayed(() -> {
                try { tg.release(); } catch (Exception ignored) { }
            }, 750);
        } catch (Exception ignored) { }
    }

    /** Si el destino elegido no tiene sitio para empezar, se cambia antes de grabar. */
    private void ensureStorageForStart() {
        if (engine == null) return;
        long need = 1_500_000_000L;
        if (storageTarget == 1) {
            long sdFree = engine.sdFreeBytes();
            if (sdFree < need && engine.freeBytesInternal() > 2_000_000_000L) {
                storageTarget = 0;
                engine.settings.storageTarget = 0;
                beepLoud();
                toast("SD sin espacio suficiente: grabando en memoria interna");
                updateStorageButtons();
            }
        } else {
            long freeInt = engine.freeBytesInternal();
            long sdFree = engine.sdFreeBytes();
            if (freeInt < need && sdFree > 2_000_000_000L) {
                storageTarget = 1;
                engine.settings.storageTarget = 1;
                beepLoud();
                toast("Memoria interna casi llena: grabando en SD");
                updateStorageButtons();
            }
        }
    }

    /** Brillo de la ventana: atenuado mientras esta el timelapse, minimo en taller. */
    private void applyScreenBrightness() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (tallerOn) lp.screenBrightness = 0.01f;
        else if (timelapse) lp.screenBrightness = 0.04f;
        else lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(lp);
    }

    private String tallerLabel() {
        return tallerOn ? "Modo taller: ON · sal ⚙ mantenido" : "Modo taller: OFF";
    }

    /** Modo taller: HUD fuera, brillo al minimo. Quedan el disparo y el ⚙. */
    private void setTaller(boolean on) {
        tallerOn = on;
        int vis = on ? View.GONE : View.VISIBLE;
        if (hudTop != null) hudTop.setVisibility(vis);
        if (panelScroll != null && on) panelScroll.setVisibility(View.GONE);
        Button[] railBtns = {btnRailFocus, btnRailEv, btnRailZebra, btnRailFlash, btnRailVideos};
        for (Button b : railBtns) if (b != null) b.setVisibility(vis);
        applyScreenBrightness();
        if (btnTaller != null) btnTaller.setText(tallerLabel());
        refreshHud();
        toast(on ? "Modo taller: pantalla al minimo y HUD fuera" : "Modo taller apagado");
    }

    /**
     * Deja el HUD como al abrir la app: sin cebras, peaking ni histograma,
     * cuadricula y nivel puestos, sin guias, brillo normal y taller fuera.
     * Sirve cuando se activan modos sin querer encima de la imagen.
     */
    private void resetHud() {
        zebraOn = false;
        peakOn = false;
        histoOn = false;
        overlay.setZebraMask(null);
        overlay.setPeakMask(null);
        overlay.setHistogram(null);
        overlay.setGrid(true);
        levelOn = true;
        overlay.setLevelEnabled(true);
        guideAspect = 0f;
        overlay.setGuideAspect(0f);
        if (btnRaw != null) btnRaw.setText("GUAAS");
        if (btnGrid != null) btnGrid.setText("GRID");
        wbPickMode = false;
        greenRef = false;
        overlay.clearGreenSample();
        if (tallerOn) setTaller(false);
        // vuelve al modo de siempre: 4K 30 (aunque viniera de un timelapse)
        timelapse = false;
        want4k = true;
        openGate = false;
        engine.setPreview4x3(false);
        engine.settings.videoFps = 30;
        refreshVideoTags();
        applyScreenBrightness();
        saveSetup();
        startAnalyzer();
        refreshHud();
        toast("HUD reiniciado · 4K 30");
    }

    /** Recalcula el tamaño de video y las etiquetas del panel y del HUD. */
    private void refreshVideoTags() {
        if (engine == null) return;
        Size s = engine.pickVideoSize(want4k, engine.settings.videoFps, openGate);
        engine.setVideoSize(s);
        if (btnFps != null) {
            btnFps.setText("FPS " + engine.settings.videoFps + " · " + engine.fpsSummary(engine.settings.videoFps));
        }
        if (btnVideoRes != null) btnVideoRes.setText(videoResLabel());
        updateStorageButtons();
        refreshHud();
    }

    /** Comparte INFO + sonda de este telefono (util para reportar en el repo). */
    private void shareInfo() {
        StringBuilder sb = new StringBuilder();
        String version = "?";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        sb.append("CamFerL ").append(version).append("\n");
        sb.append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append(" \u00b7 Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n\n");
        if (engine != null) sb.append(engine.describe());
        try {
            java.io.File dir = getExternalFilesDir("probe");
            java.io.File f = dir == null ? null : new java.io.File(dir, "sonda.txt");
            if (f != null && f.exists()) {
                sb.append("\n--- SONDA ---\n");
                sb.append(new String(java.nio.file.Files.readAllBytes(f.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) { }
        String text = sb.toString();
        if (text.length() > 60000) text = text.substring(0, 60000);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "CamFerL sonda " + Build.MODEL);
        send.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, "Compartir sonda/INFO"));
    }

    // ------------------------------------------------------------------ videos

    private String fmtDur(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void showVideos() {
        if (videosOverlay == null || videosListBox == null) return;
        videosOverlay.setVisibility(View.VISIBLE);
        playerBox.setVisibility(View.GONE);
        videosListPane.setVisibility(View.VISIBLE);
        videosListBox.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("Buscando videos...");
        loading.setTextColor(0xFFEDEDED);
        loading.setPadding(0, dp(8), 0, 0);
        videosListBox.addView(loading);
        new Thread(() -> {
            java.util.List<String[]> rows = queryVideos();
            ui.post(() -> fillVideoList(rows));
        }).start();
    }

    /** name, subinfo, uri, size, durMs, "WxH" por fila (Movies/CamFerL). */
    private java.util.List<String[]> queryVideos() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try {
            String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE, MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT};
            try (Cursor c = getContentResolver().query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
                    MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    new String[]{"%CamFerL%"},
                    MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                if (c != null) {
                    while (c.moveToNext()) {
                        long id = c.getLong(0);
                        String name = c.getString(1);
                        long size = c.getLong(2);
                        long dur = c.getLong(3);
                        int w = c.getInt(4), h = c.getInt(5);
                        String uri = ContentUris.withAppendedId(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString();
                        String sub = w + "x" + h + " \u00b7 " + fmtDur(dur) + " \u00b7 "
                                + String.format(Locale.US, "%.0f MB", size / 1e6)
                                + (dur > 0 ? " \u00b7 " + Math.round(size * 8.0 / (dur / 1000.0) / 1e6)
                                        + " Mbps" : "");
                        out.add(new String[]{name, sub, uri,
                                String.valueOf(size), String.valueOf(dur), w + "x" + h});
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.w("CamFerL", "listar videos", e);
        }
        return out;
    }

    private void fillVideoList(java.util.List<String[]> rows) {
        if (videosListBox == null) return;
        videosListBox.removeAllViews();
        if (rows.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Sin videos todavia en Movies/CamFerL.");
            empty.setTextColor(0xFFB0BEC5);
            empty.setPadding(0, dp(8), 0, 0);
            videosListBox.addView(empty);
            return;
        }
        for (String[] row : rows) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(4), dp(8), dp(4), dp(8));
            item.setClickable(true);
            ImageView thumb = new ImageView(this);
            thumb.setTag(row[2]);
            thumb.setBackgroundColor(0xFF222222);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            item.addView(thumb, new LinearLayout.LayoutParams(dp(112), dp(63)));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = new TextView(this);
            nameTv.setText(row[0]);
            nameTv.setTextColor(0xFFFFFFFF);
            nameTv.setTextSize(13);
            nameTv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            texts.addView(nameTv);
            TextView subTv = new TextView(this);
            subTv.setText(row[1]);
            subTv.setTextColor(0xFFB0BEC5);
            subTv.setTextSize(11);
            texts.addView(subTv);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = dp(10);
            item.addView(texts, tlp);
            item.setOnClickListener(v -> openPlayer(row));
            videosListBox.addView(item);
            loadThumb(row[2], thumb);
            View sep = new View(this);
            sep.setBackgroundColor(0x33FFFFFF);
            videosListBox.addView(sep, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        }
    }

    private void loadThumb(String uriStr, ImageView into) {
        Bitmap cached = thumbCache.get(uriStr);
        if (cached != null) {
            into.setImageBitmap(cached);
            return;
        }
        thumbExec.execute(() -> {
            Bitmap bmp = null;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(this, android.net.Uri.parse(uriStr));
                bmp = r.getScaledFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        224, 126);
            } catch (Exception ignored) { }
            try { r.release(); } catch (Exception ignored) { }
            if (bmp == null) return;
            if (thumbCache.size() > 40) thumbCache.clear();
            thumbCache.put(uriStr, bmp);
            final Bitmap fb = bmp;
            ui.post(() -> {
                if (uriStr.equals(into.getTag())) into.setImageBitmap(fb);
            });
        });
    }

    private void openPlayer(String[] row) {
        if (playerBox == null || playerView == null) return;
        videosListPane.setVisibility(View.GONE);
        playerBox.setVisibility(View.VISIBLE);
        android.net.Uri uri = android.net.Uri.parse(row[2]);
        playerInfo.setText(row[0] + "\n" + row[1]);
        playerView.setVideoURI(uri);
        playerView.setOnPreparedListener(mp -> {
            int vw = mp.getVideoWidth(), vh = mp.getVideoHeight();
            if (vw > 0 && vh > 0 && playerBox.getWidth() > 0 && playerBox.getHeight() > 0) {
                float sc = Math.min((float) playerBox.getWidth() / vw,
                        (float) playerBox.getHeight() / vh);
                playerView.setLayoutParams(new FrameLayout.LayoutParams(
                        Math.max(1, (int) (vw * sc)), Math.max(1, (int) (vh * sc)),
                        Gravity.CENTER));
            }
            playerView.start();
        });
        String base = row[0].replaceAll("\\.mp4$", "");
        new Thread(() -> {
            String extra = "";
            try {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                r.setDataSource(this, uri);
                String mime = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
                String fps = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
                String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                r.release();
                if (mime != null) extra += "\nCodec: " + mime;
                if (fps != null) extra += " \u00b7 " + fps + " fps";
                if (rot != null) extra += " \u00b7 rotaci\u00f3n " + rot + "\u00b0";
            } catch (Exception ignored) { }
            try {
                boolean hasGyro = false;
                try (Cursor c = getContentResolver().query(
                        MediaStore.Files.getContentUri("external"),
                        new String[]{MediaStore.MediaColumns.DISPLAY_NAME},
                        MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                        new String[]{base + "%"}, null)) {
                    if (c != null) {
                        while (c.moveToNext()) {
                            String n = c.getString(0);
                            if (n != null && (n.contains(".gcsv") || n.contains(".gyro."))) {
                                hasGyro = true;
                                break;
                            }
                        }
                    }
                }
                if (hasGyro) extra += "\nGiroscopio: s\u00ed (listo para Gyroflow)";
            } catch (Exception ignored) { }
            final String ex = extra;
            ui.post(() -> {
                if (playerInfo != null && playerBox.getVisibility() == View.VISIBLE) {
                    playerInfo.setText(row[0] + "\n" + row[1] + ex);
                }
            });
        }).start();
    }

    private void closePlayer() {
        try {
            if (playerView != null) playerView.stopPlayback();
        } catch (Exception ignored) { }
        if (playerBox != null) playerBox.setVisibility(View.GONE);
        if (videosListPane != null) videosListPane.setVisibility(View.VISIBLE);
    }

    private void closeVideos() {
        closePlayer();
        if (videosOverlay != null) videosOverlay.setVisibility(View.GONE);
    }

    private void toggleQuickSheet() {
        if (quickSheet == null) return;
        if (quickSheet.getVisibility() == View.VISIBLE) {
            quickSheet.setVisibility(View.GONE);
            if (sheetScrim != null) sheetScrim.setVisibility(View.GONE);
        } else {
            refreshHud();
            if (sheetScrim != null) sheetScrim.setVisibility(View.VISIBLE);
            quickSheet.setVisibility(View.VISIBLE);
        }
    }


    private void resetActiveCtlToAuto() {
        if (engine == null || activeCtl.isEmpty()) return;
        switch (activeCtl) {
            case "wb":
                engine.settings.manualWb = false; engine.settings.useLockedGains = false;
                clearLookPip();
                break;
            case "iso":
            case "shut":
                engine.settings.manualAe = false; aeLocked = false; break;
            case "focus":
                engine.settings.afMode = CameraEngine.AF_CONTINUOUS; break;
            case "zoom":
                engine.settings.zoom = 1f; break;
            case "ev":
                engine.settings.evSteps = 0; break;
            case "tint":
                engine.settings.tint = 0f; break;
        }
        engine.apply();
        if ("focus".equals(activeCtl)) closeCtlStrip();
        else openCtl(activeCtl);
        refreshHud();
    }

    private void closeCtlStrip() {
        ctlStrip.setVisibility(View.GONE);
        activeCtl = "";
    }

    public void refreshHud() {
        if (engine == null) return;
        Size vs = engine.getVideoSize();
        boolean is4k = vs != null && vs.getWidth() >= 3840;
        if (vBadgeRes != null) {
            vBadgeRes.setText(resTag());
            if (btnZoomPreset != null) {
                btnZoomPreset.setText(zoomPresetLabel() + " \u21C4");
            }
            if (vBadgeNext != null) vBadgeNext.setText("→ " + resTagNext());

        }
        if (vFps != null) vFps.setText(String.valueOf(engine.settings.videoFps));
        if (vLens != null) {
            float eq = engine.equivFocalMm();
            vLens.setText(String.format(Locale.US, "%dmm (%.1fx)",
                    Math.round(eq > 0 ? eq : 26), engine.settings.zoom));
        }
        if (btnLens != null) btnLens.setText("Lente: " + engine.currentLensShort());
        if (btnSlow != null) btnSlow.setText(slowMoLabel());
        if (btnTonemap != null) btnTonemap.setText(toneCurveLabel());
        if (vShut != null) {
            vShut.setText(engine.settings.manualAe ? CameraEngine.fmtShutter(engine.settings.exposureNs) : "AUTO");
        }
        if (vIso != null) vIso.setText(engine.settings.manualAe ? String.valueOf(engine.settings.iso) : "AUTO");
        if (vWb != null) {
            vWb.setText(engine.settings.manualWb
                    ? (engine.settings.useLockedGains ? "LOCK" : engine.settings.kelvin + "K")
                    : "AUTO");
        }
        if (vTint != null) vTint.setText(String.format(Locale.US, "%+.0f", engine.settings.tint * 100f));
        // como en Blackmagic: valor manual en ambar, automatico en blanco
        {
            int man = ACCENT, auto = 0xFFEDEDED;
            CameraEngine.Settings hs = engine.settings;
            if (vShut != null) vShut.setTextColor(hs.manualAe ? man : auto);
            if (vIso != null) vIso.setTextColor(hs.manualAe ? man : auto);
            if (vWb != null) vWb.setTextColor(hs.manualWb ? man : auto);
            if (vTint != null) vTint.setTextColor(hs.tint != 0f ? man : auto);
        }
        refreshLocks();
        // al soltar el WB (o mover el Kelvin a mano) el recuadro ya no pinta nada
        if (!wbLookOn()) clearLookPip();
        // el WB puede quedar fijado desde AJUSTES (Bloquear WB / Pantalla verde):
        // el panel manual tiene que reflejarlo y dejar mover temperatura y tinte
        if (cbWb != null && cbWb.isChecked() != engine.settings.manualWb) {
            cbWb.setChecked(engine.settings.manualWb);
            updateEnabled();
        }
        if (lblZoom != null) updateZoomLabel();

        if (btnRailEv != null) btnRailEv.setTextColor(aeLocked ? ACCENT : 0xFFEDEDED);
        if (btnRailFocus != null) {
            btnRailFocus.setText(engine.afModeShort());
            // el bloqueo de lente se refleja tambien en el boton de enfoque
            btnRailFocus.setTextColor(lensLocked ? ACCENT : 0xFFEDEDED);
        }
        if (btnRailZebra != null) btnRailZebra.setTextColor((zebraOn || peakOn) ? ACCENT : 0xFFEDEDED);
        if (btnRailFlash != null) {
            btnRailFlash.setTextColor(engine.settings.torch ? ACCENT : 0xFFEDEDED);
            btnRailFlash.setVisibility(engine.flashAvailable() && uiShow("ui_luz")
                    ? View.VISIBLE : View.GONE);
        }
        if (btnVideoRes != null && vs != null) {
            btnVideoRes.setText(videoResLabel());
        }
        // los botones de modo tienen que decir en que estado estan
        if (btnTimelapse != null) {
            btnTimelapse.setText(timelapse ? "Timelapse: ON" : "Timelapse: OFF");
        }
        if (btnAudio != null) btnAudio.setText(audioLabel());
        // RAW solo donde el HAL lo anuncia (en el A16 no existe la capacidad)
        if (cbRaw != null) {
            boolean hasRaw = engine.hasRaw();
            cbRaw.setEnabled(hasRaw && !videoMode);
            cbRaw.setAlpha(hasRaw && !videoMode ? 1f : 0.45f);
            cbRaw.setText(hasRaw
                    ? "RAW (DNG) en fotos: " + engine.getRawSize().getWidth() + "x"
                            + engine.getRawSize().getHeight()
                    : "RAW (DNG) en fotos: no soportado en este telefono");
            if (!hasRaw && cbRaw.isChecked()) cbRaw.setChecked(false);
        }
        if (btnTaller != null) btnTaller.setText(tallerLabel());
        updateCtlLabel();
        refreshAudioMenu();
        refreshMicBar();
    }

    private void buildQuickSheet(FrameLayout root) {
        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setClipChildren(true);
        sc.setClipToPadding(true);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable qbg = new GradientDrawable();
        qbg.setColor(0xF00A0A0A);
        qbg.setCornerRadius(dp(16));
        qbg.setStroke(dp(1), 0x55FFFFFF);
        box.setBackground(qbg);
        box.setPadding(dp(8), dp(8), dp(8), dp(8));

        TextView t = new TextView(this);
        t.setText("AJUSTES Y MANUAL");
        t.setTextColor(ACCENT);
        t.setTextSize(12);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(dp(4), 0, 0, dp(4));
        box.addView(t);

        // Los sliders manuales viven AQUI, en la misma hoja (antes era otra
        // pantalla tras "Panel manual"): buildPanel() los crea en `panel` y
        // buildUi() los trasplanta a este hueco, justo bajo el titulo.
        sheetBox = box;
        manualHost = new LinearLayout(this);
        manualHost.setOrientation(LinearLayout.VERTICAL);
        box.addView(manualHost);

        box.addView(qHeader("FORMATO DE VIDEO"));

        box.addView(qRow(
                qBtn("1080p / 4K", v -> { toggleResDirect(); }),
                qBtn("24 / 30 fps", v -> toggleFpsDirect())));

        // timelapse / tomas largas: 1080p y solo 30 o 60 fps
        btnTimelapse = qBtn(timelapse ? "Timelapse: ON" : "Timelapse: OFF",
                v -> setTimelapse(!timelapse));
        box.addView(qRow(btnTimelapse, qBtn("30 / 60 fps", v -> cycleTimelapseFps())));

        // modo foto/video y temporizador: botones que existian pero nunca
        // se anadieron a ninguna pantalla
        btnMode.setVisibility(View.VISIBLE);
        box.addView(qRow(btnMode, btnTimer));

        btnLens = miniWide("Lente: ...");
        btnLens.setOnClickListener(v -> cycleLens());
        box.addView(btnLens);

        btnSlow = miniWide(slowMoLabel());
        btnSlow.setOnClickListener(v -> toggleSlowMo());
        box.addView(btnSlow);

        box.addView(qHeader("ALMACENAMIENTO"));
        btnStore = qBtn("Interno", v -> setStorageTarget(0));
        btnStoreSd = qBtn("SD", v -> setStorageTarget(1));
        box.addView(qRow(btnStore, btnStoreSd));

        // monitor: el movil abre el puerto 8080 y otro movil o un PC ve el
        // preview en el navegador (misma WiFi, o el hotspot de este movil)
        btnMonitor = miniWide("Monitor WiFi: OFF");
        btnMonitor.setOnClickListener(v -> toggleMonitor());
        box.addView(btnMonitor);
        vMonitorUrl = new TextView(this);
        vMonitorUrl.setTextSize(10);
        vMonitorUrl.setTextColor(0xFFB0BEC5);
        vMonitorUrl.setPadding(dp(6), dp(1), dp(6), dp(3));
        vMonitorUrl.setVisibility(View.GONE);
        box.addView(vMonitorUrl);

        box.addView(qHeader("COLOR Y EXPOSICION"));

        // pantalla verde: el verde y la exposicion no cambian entre tomas
        box.addView(qRow(
                qBtn("Pantalla verde", v -> greenScreenMode()),
                qBtn("WB + AE a AUTO", v -> {
                    engine.settings.gradingFlat = false;
                    engine.unlockWhiteBalance();
                    engine.unlockExposure();
                    wbLocked = false;
                    aeLocked = false;
                    greenRef = false;
                    overlay.clearGreenSample();
                    clearLookPip();
                    startAnalyzer();
                    refreshHud();
                    toast("WB y AE en AUTO");
                })));

        // Perfil grading: WB y AE clavados en la luz actual (toma
        // consistente para gradar despues); se suelta con WB + AE a AUTO
        Button btnGrading = miniWide("Perfil grading plano (WB + AE fijados)");
        btnGrading.setOnClickListener(v -> {
            if (engine == null) return;
            // la base plana ya sale mas oscura que la normal: se fija la
            // exposicion sin el -0.3 EV de margen, no con el
            engine.settings.gradingFlat = true;
            engine.settings.evSteps = 0;
            engine.apply();
            ui.postDelayed(() -> {
                if (engine == null) return;
                boolean wbOk = engine.lockWhiteBalance();
                boolean aeOk = engine.lockExposure();
                wbLocked = wbOk;
                aeLocked = aeOk;
                if (wbOk && cbWb != null) cbWb.setChecked(true);
                refreshHud();
                toast("Perfil grading plano: WB " + (wbOk ? "fijado" : "sin medida")
                        + " \u00b7 AE " + (aeOk ? "fijado" : "sin medida")
                        + " (suelta con WB + AE a AUTO)");
            }, 650);
        });
        box.addView(btnGrading);

        btnTonemap = miniWide(toneCurveLabel());
        btnTonemap.setOnClickListener(v -> cycleToneCurve());
        box.addView(btnTonemap);

        // cuentagotas: fija el WB sobre un punto neutro de la escena
        box.addView(qRow(
                qBtn("Cuentagotas WB", v -> {
                    // se cierra la hoja: el toque tiene que llegar al preview
                    wbPickMode = true;
                    toggleQuickSheet();
                    toast("Toca una zona neutra de la imagen");
                }),
                qBtn("Verde ref", v -> {
                    greenRef = !greenRef;
                    greenRefRatio = 0f;
                    if (!greenRef) overlay.clearGreenSample();
                    startAnalyzer();
                    toast(greenRef ? "Verde de referencia en el centro" : "Referencia de verde apagada");
                })));

        box.addView(qHeader("AYUDAS DE MONITOR"));

        box.addView(qRow(
                qBtn("Cebras", v -> {
                    zebraOn = !zebraOn;
                    if (!zebraOn) overlay.setZebraMask(null);
                    startAnalyzer();
                    refreshHud();
                }),
                qBtn("Peaking", v -> {
                    peakOn = !peakOn;
                    if (!peakOn) overlay.setPeakMask(null);
                    startAnalyzer();
                    refreshHud();
                })));

        box.addView(qRow(
                qBtn("Histograma", v -> {
                    histoOn = !histoOn;
                    if (!histoOn) overlay.setHistogram(null);
                    startAnalyzer();
                    refreshHud();
                }),
                qBtn("Cuadr\u00edcula", v -> {
                    overlay.setGrid(!overlay.isGrid());
                    refreshHud();
                })));

        box.addView(qHeader("ENFOQUE"));

        box.addView(qRow(
                qBtn("AF-C continuo", v -> setAfMode(CameraEngine.AF_CONTINUOUS)),
                qBtn("AF-S al tocar", v -> setAfMode(CameraEngine.AF_SINGLE))));

        box.addView(qRow(
                qBtn("\u221e infinito", v -> setAfMode(CameraEngine.AF_INFINITY)),
                qBtn("MAN manual", v -> setAfMode(CameraEngine.AF_MANUAL))));

        box.addView(qRow(
                qBtn("Gu\u00eda 2.39", v -> {
                    guideAspect = guideAspect == 2.39f ? 0f : 2.39f;
                    overlay.setGuideAspect(guideAspect);
                    refreshHud();
                }),
                qBtn("Nivel", v -> {
                    levelOn = !levelOn;
                    overlay.setLevelEnabled(levelOn);
            updateGyroLevelRegistration();
                })));

        box.addView(qRow(
                qBtn("Bloquear WB", v -> {
                    if (!engine.lockWhiteBalance()) toast("WB a\u00fan sin medida");
                    else { wbLocked = true; startAnalyzer(); toast("WB bloqueado"); }
                    refreshHud();
                }),
                qBtn("AE Lock", v -> {
                    if (!engine.lockExposure()) toast("AE a\u00fan sin medida");
                    else { aeLocked = true; toast("Exposici\u00f3n bloqueada"); }
                    refreshHud();
                })));

        box.addView(qRow(
                qBtn("Obturaci\u00f3n 180\u00b0", v -> { engine.shutter180(); refreshHud(); toast("Obturaci\u00f3n 180\u00b0"); }),
                qBtn("Girar preview", v -> {
                    rotatePreviewBy90();
                })));

        box.addView(qHeader("AUDIO"));

        // el audio vive en su propio menu, que sale al tocar la barra del
        // micro en el HUD; aqui queda el acceso directo
        Button openAudio = miniWide("Audio y micro: abrir menú");
        openAudio.setOnClickListener(v -> {
            if (quickSheet != null && quickSheet.getVisibility() == View.VISIBLE) toggleQuickSheet();
            toggleAudioMenu();
        });
        box.addView(openAudio);

        box.addView(qHeader("APARIENCIA Y SISTEMA"));

        btnTaller = miniWide(tallerLabel());
        btnTaller.setOnClickListener(v -> setTaller(!tallerOn));
        box.addView(btnTaller);

        // que se ve en la pantalla de grabacion: cada casilla se guarda
        box.addView(qHeader("INTERFAZ PRINCIPAL (se guarda)"));
        box.addView(uiCheck("Boton AF", "ui_af", btnRailFocus));
        box.addView(uiCheck("Boton +EV", "ui_ev", btnRailEv));
        box.addView(uiCheck("Boton ZEB", "ui_zeb", btnRailZebra));
        box.addView(uiCheck("Boton LUZ (flash)", "ui_luz", btnRailFlash));

        box.addView(uiCheck("Celda TINT del HUD", "ui_tint",
                vTint == null ? null : (View) vTint.getParent()));
        box.addView(uiCheck("Bateria del HUD", "ui_bat", vBat));

        // Info del telefono, sonda del HAL y diagnostico: botones que ya
        // existian pero nunca llegaron a ninguna pantalla
        box.addView(qRow(
                qBtn("Llenar pantalla", v -> {
                    fillOn = !fillOn;
                    preview.setFillScreen(fillOn);
                    getPreferences(MODE_PRIVATE).edit().putBoolean("preview_fill", fillOn).apply();
                    if (cbFill != null) cbFill.setChecked(fillOn);
                    toast(fillOn ? "Preview a pantalla completa" : "Preview encajado 16:9");
                }),
                btnInfo));
        box.addView(qRow(btnProbe, btnDump));

        // RAW/DNG en fotos: solo si el HAL lo anuncia (LEVEL_3/FULL con cap RAW).
        // refreshHud() lo habilita/deshabilita segun el telefono.
        cbRaw = check("RAW (DNG) en fotos: detectando telefono...");
        cbRaw.setOnCheckedChangeListener((b, c) -> {
            if (engine == null) { if (c) cbRaw.setChecked(false); return; }
            if (c && videoMode) {
                toast("RAW es para fotos: cambia a FOTO primero");
                cbRaw.setChecked(false);
                return;
            }
            if (c && engine.isRecording()) {
                toast("Para la grabacion para activar RAW");
                cbRaw.setChecked(false);
                return;
            }
            engine.setRawEnabled(c);
            if (c) toast("RAW (DNG) activo al capturar fotos");
        });
        box.addView(cbRaw);

        // vuelve el HUD a como arranca la app (quita cebras, peaking, guias...)
        btnResetHud = miniWide("Reiniciar HUD");
        btnResetHud.setOnClickListener(v -> resetHud());
        box.addView(btnResetHud);

        Button btnVideos = miniWide("Ver videos");
        btnVideos.setOnClickListener(v -> {
            toggleQuickSheet();
            showVideos();
        });
        box.addView(btnVideos);

        Button bClose2 = qBtn("Cerrar", v -> toggleQuickSheet());
        LinearLayout.LayoutParams lpC =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lpC.setMargins(dp(2), dp(2), dp(2), dp(2));
        box.addView(bClose2, lpC);

        sc.addView(box);
        quickSheet = sc;

        // capa transparente: tocar fuera de la hoja la cierra
        sheetScrim = new View(this);
        sheetScrim.setBackgroundColor(0x55000000);
        sheetScrim.setOnClickListener(v -> toggleQuickSheet());
        sheetScrim.setVisibility(View.GONE);
        root.addView(sheetScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(
                dp(320), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        qlp.bottomMargin = dp(12);
        qlp.rightMargin = dp(76);
        sheetLp = qlp;
        root.addView(sc, qlp);
        sc.setVisibility(View.GONE);
    }

    /** Cabecera de seccion dentro de la hoja de ajustes. */
    private TextView qHeader(String text) {
        TextView h = new TextView(this);
        h.setText(text);
        h.setTextColor(ACCENT);
        h.setTextSize(11);
        h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        h.setPadding(dp(4), dp(10), dp(4), dp(4));
        return h;
    }

    private Button qBtn(String text, android.view.View.OnClickListener l) {
        Button b = mini(text);
        b.setTextSize(11);
        b.setAllCaps(false);
        b.setPadding(dp(3), 0, dp(3), 0);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout qRow(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp1.setMargins(dp(2), dp(2), dp(2), dp(2));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp2.setMargins(dp(2), dp(2), dp(2), dp(2));
        r.addView(a, lp1);
        r.addView(b, lp2);
        return r;
    }

    private Button miniWide(String text) {
        Button b = mini(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        lp.setMargins(0, dp(3), 0, dp(3));
        b.setLayoutParams(lp);
        b.setTextSize(11);
        return b;
    }

    private Button makeShutter() {
        Button b = new Button(this);
        b.setText("");
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xFFFFFFFF);
        g.setStroke(dp(3), 0xFF222222);
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(56));
        lp.setMargins(0, 0, 0, 0);
        b.setLayoutParams(lp);
        b.setContentDescription("Grabar");
        return b;
    }

    /** Boton pequeA+o para la barra compacta. */
    private Button mini(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(10);
        b.setTextColor(0xFFEDEDED);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x3DFFFFFF);
        g.setCornerRadius(dp(12));
        b.setBackground(g);
        b.setPadding(dp(8), dp(3), dp(8), dp(3));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    // ------------------------------------------------------------------ control activo

    /** Fundido del preview al cambiar de lente: el paron del HAL se nota menos. */
    private void fadePreviewForSwitch() {
        if (preview == null) return;
        preview.animate().cancel();
        preview.animate().alpha(0.12f).setDuration(160).start();
    }

    private void restorePreviewFade() {
        if (preview == null) return;
        preview.animate().alpha(1f).setDuration(320).start();
    }

    private void switchToLensUi(String id, float zoom) {
        if (engine == null) return;
        if (engine.isRecording()) { toast("Para de grabar para cambiar de lente"); return; }
        if (lensLocked) { toast("Lente bloqueada: suelta el candadito"); return; }
        engine.settings.zoom = zoom;
        saveSetup();
        fadePreviewForSwitch();
        engine.switchToLens(id);
        engine.apply();
        ui.postDelayed(this::afterLensSwitch, 900);
    }

    private void afterLensSwitch() {
        if (engine == null) return;
        restorePreviewFade();
        engine.setVideoSize(engine.pickVideoSize(want4k, engine.settings.videoFps, openGate));
        applyPreviewRotation();
        if (ctlChipScroll != null) ctlChipScroll.setVisibility(View.GONE);
        updateCtlLabel();
        refreshVideoTags();
        toast(engine.currentLensLabel());
    }

    /** Despliega/plega la fila de presets (lente, WB, ISO, obturacion). */
    private void toggleCtlChips() {
        if (ctlChipRow == null || ctlChipScroll == null) return;
        if (ctlChipScroll.getVisibility() == View.VISIBLE) {
            ctlChipScroll.setVisibility(View.GONE);
        } else {
            buildCtlChips();
        }
        updateCtlLabel();
    }

    private void addChip(String label, boolean active, Runnable action) {
        Button chip = mini(label);
        chip.setTextSize(11);
        chip.setTextColor(active ? ACCENT : 0xFFEDEDED);
        if (active) chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        chip.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        lp.setMargins(dp(2), dp(1), dp(2), dp(4));
        ctlChipRow.addView(chip, lp);
    }

    private void buildCtlChips() {
        if (ctlChipRow == null || ctlChipScroll == null || engine == null) return;
        ctlChipRow.removeAllViews();
        switch (activeCtl) {
            case "zoom":
                buildLensChips();
                return;
            case "wb": {
                addChip("AUTO", !engine.settings.manualWb, () -> {
                    engine.settings.manualWb = false;
                    engine.settings.useLockedGains = false;
                    clearLookPip();
                    engine.apply();
                    openCtl("wb");
                    buildCtlChips();
                });
                int[] kelvins = {2700, 3200, 4000, 4500, 5600, 6500};
                for (int k : kelvins) {
                    boolean act = engine.settings.manualWb && !engine.settings.useLockedGains
                            && Math.abs(engine.settings.kelvin - k) <= 60;
                    addChip(k + "K", act, () -> {
                        engine.settings.kelvin = k;
                        engine.settings.manualWb = true;
                        engine.settings.useLockedGains = false;
                        clearLookPip();
                        engine.apply();
                        openCtl("wb");
                        buildCtlChips();
                    });
                }
                break;
            }
            case "iso": {
                addChip("AUTO", !engine.settings.manualAe, () -> {
                    engine.settings.manualAe = false;
                    aeLocked = false;
                    engine.apply();
                    openCtl("iso");
                    buildCtlChips();
                });
                int[] isos = {100, 200, 400, 800, 1600, 3200};
                for (int v : isos) {
                    if (v < isoMin || v > isoMax) continue;
                    boolean act = engine.settings.manualAe && engine.settings.iso == v;
                    addChip(String.valueOf(v), act, () -> {
                        if (!engine.settings.manualAe) {
                            long cur = engine.getExposureNow();
                            if (cur > 0) engine.settings.exposureNs = cur;
                        }
                        engine.settings.iso = v;
                        engine.settings.manualAe = true;
                        engine.apply();
                        openCtl("iso");
                        buildCtlChips();
                    });
                }
                break;
            }
            case "shut": {
                addChip("AUTO", !engine.settings.manualAe, () -> {
                    engine.settings.manualAe = false;
                    aeLocked = false;
                    engine.apply();
                    openCtl("shut");
                    buildCtlChips();
                });
                long[] speeds = {41666667L, 20000000L, 16666667L, 8333333L,
                        4000000L, 2000000L, 1000000L};
                for (long ns : speeds) {
                    if (ns < expMinNs || ns > expMaxNs) continue;
                    boolean act = engine.settings.manualAe
                            && Math.abs(engine.settings.exposureNs - ns) <= ns * 0.03;
                    addChip(CameraEngine.fmtShutter(ns), act, () -> {
                        if (!engine.settings.manualAe) {
                            int cur = engine.getIsoNow();
                            if (cur > 0) engine.settings.iso = cur;
                        }
                        engine.settings.exposureNs = ns;
                        engine.settings.manualAe = true;
                        engine.apply();
                        openCtl("shut");
                        buildCtlChips();
                    });
                }
                break;
            }
            default:
                return;
        }
        ctlChipScroll.setVisibility(View.VISIBLE);
    }

    private void buildLensChips() {
        if (ctlChipRow == null || ctlChipScroll == null || engine == null) return;
        ctlChipRow.removeAllViews();
        java.util.List<CameraEngine.LensInfo> lenses = engine.backLenses();
        if (lenses.isEmpty()) {
            ctlChipScroll.setVisibility(View.GONE);
            return;
        }
        float baseEq = engine.mainEquivFocalMm();
        java.util.List<CameraEngine.LensInfo> asc = new java.util.ArrayList<>(lenses);
        asc.sort((a, b) -> Float.compare(a.equivFocal, b.equivFocal));
        String mainId = asc.get(asc.size() - 1).id;
        boolean hasTele2x = false;
        for (CameraEngine.LensInfo li : asc) {
            if (baseEq > 0 && li.equivFocal / baseEq >= 1.8f) hasTele2x = true;
            if (Math.abs(li.equivFocal - baseEq) < 1f) mainId = li.id;
        }
        for (CameraEngine.LensInfo li : asc) {
            float ratio = baseEq > 0 ? li.equivFocal / baseEq : 1f;
            String factor = ratio < 0.75 ? "0.5x" : String.format(Locale.US, "%.1fx", ratio);
            boolean current = li.id.equals(engine.getCameraId()) && engine.settings.zoom < 1.4f;
            Button chip = mini(factor);
            chip.setTextSize(12);
            chip.setTextColor(current ? ACCENT : 0xFFEDEDED);
            if (current) chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            final String lid = li.id;
            chip.setOnClickListener(v -> switchToLensUi(lid, 1f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            lp.setMargins(dp(2), dp(1), dp(2), dp(4));
            ctlChipRow.addView(chip, lp);
        }
        if (!hasTele2x) {
            boolean cur2 = mainId.equals(engine.getCameraId())
                    && engine.settings.zoom >= 1.4f && Math.abs(engine.settings.zoom - 2f) < 0.6f;
            Button chip2 = mini("2x");
            chip2.setTextSize(12);
            chip2.setTextColor(cur2 ? ACCENT : 0xFFEDEDED);
            if (cur2) chip2.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            final String mid = mainId;
            chip2.setOnClickListener(v -> switchToLensUi(mid, 2f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            lp.setMargins(dp(2), dp(1), dp(2), dp(4));
            ctlChipRow.addView(chip2, lp);
        }
        ctlChipScroll.setVisibility(View.VISIBLE);
    }

    private void openCtl(String which) {
        if (engine == null) return;
        activeCtl = which;
        ctlStrip.setVisibility(View.VISIBLE);
        if (!"zoom".equals(which) && !"wb".equals(which)
                && !"iso".equals(which) && !"shut".equals(which) && ctlChipScroll != null) {
            ctlChipScroll.setVisibility(View.GONE);
            if (ctlChipRow != null) ctlChipRow.removeAllViews();
        }
        int p = 0;
        switch (which) {
            case "wb":
                p = kelvinProgress(engine.settings.kelvin);
                break;
            case "iso": {
                // en AUTO el slider se coloca en lo que esta midiendo la camara,
                // si no parece que no ha pasado nada
                int v = engine.settings.manualAe ? engine.settings.iso : engine.getIsoNow();
                p = progressFromIso(v > 0 ? v : engine.settings.iso);
                break;
            }
            case "shut": {
                long v = engine.settings.manualAe ? engine.settings.exposureNs : engine.getExposureNow();
                p = progressFromExposure(v > 0 ? v : engine.settings.exposureNs);
                break;
            }
            case "focus":
                p = focusMax <= 0f ? 0
                        : Math.round(1000f * engine.settings.focusDiopters / focusMax);
                break;
            case "zoom":
                p = zoomMax <= 1f ? 0
                        : Math.round(1000f * (engine.settings.zoom - 1f) / (zoomMax - 1f));
                break;
        }
        sbCtl.setProgress(Math.max(0, Math.min(1000, p)));
        updateCtlLabel();
    }

    private void nudgeCtl(int delta) {
        int p = Math.max(0, Math.min(1000, sbCtl.getProgress() + delta));
        sbCtl.setProgress(p);
        applyCtl(p);
    }

    private void applyCtl(int p) {
        if (engine == null) return;
        switch (activeCtl) {
            case "wb":
                engine.settings.kelvin = kelvinFromProgress(p);
                engine.settings.useLockedGains = false;
                engine.settings.manualWb = true;
                break;
            case "iso":
                if (!engine.settings.manualAe) {
                    long cur = engine.getExposureNow();
                    if (cur > 0) engine.settings.exposureNs = cur;
                }
                engine.settings.iso = isoFromProgress(p);
                engine.settings.manualAe = true;
                break;
            case "shut":
                if (!engine.settings.manualAe) {
                    int cur = engine.getIsoNow();
                    if (cur > 0) engine.settings.iso = cur;
                }
                engine.settings.exposureNs = exposureFromProgress(p);
                engine.settings.manualAe = true;
                break;
            case "focus":
                engine.settings.focusDiopters = focusFromProgress(p);
                engine.settings.afMode = CameraEngine.AF_MANUAL;
                break;
            case "zoom":
                engine.settings.zoom = 1f + (zoomMax - 1f) * p / 1000f;
                break;
        }
        engine.apply();
        if (!wbLookOn()) clearLookPip();
        updateCtlLabel();
        status.setText(engine.settingsSummary());
    }

    private void updateCtlLabel() {
        if (lblCtl == null || engine == null) return;
        String s;
        switch (activeCtl) {
            case "wb":
                s = engine.settings.manualWb ? "WB " + engine.settings.kelvin + "K" : "WB AUTO";
                break;
            case "iso":
                s = engine.settings.manualAe ? "ISO " + engine.settings.iso : "ISO AUTO";
                break;
            case "shut":
                s = engine.settings.manualAe
                        ? CameraEngine.fmtShutter(engine.settings.exposureNs) : "SHUTTER AUTO";
                break;
            case "focus": {
                float d = engine.settings.focusDiopters;
                if (engine.settings.afMode == CameraEngine.AF_MANUAL) {
                    s = "F " + (d <= 0.01f ? "inf" : CameraEngine.fmtFocus(d));
                } else {
                    s = "F " + engine.afModeShort();
                }
                break;
            }
            case "zoom":
                s = String.format(Locale.US, "%.2fx · %dpx", engine.settings.zoom,
                        engine.detailWidthAt(engine.settings.zoom));
                break;
            default:
                s = "";
                break;
        }
        if ("zoom".equals(activeCtl) || "wb".equals(activeCtl)
                || "iso".equals(activeCtl) || "shut".equals(activeCtl)) {
            s += (ctlChipScroll != null && ctlChipScroll.getVisibility() == View.VISIBLE
                    ? " \u25BC" : " \u25B2");
        }
        lblCtl.setText(s);
    }

    private Button pill(String text) {        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTextColor(0xFFEDEDED);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x33FFFFFF);
        g.setCornerRadius(dp(18));
        b.setBackground(g);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void buildPanel() {
        TextView title = new TextView(this);
        title.setText("CONTROLES MANUALES");
        title.setTextColor(ACCENT);
        title.setTextSize(13);
        title.setPadding(0, 0, 0, dp(6));
        panel.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Toca la imagen para enfocar/medir. Los sliders se aplican en vivo.");
        hint.setTextColor(0xFF9E9E9E);
        hint.setTextSize(10);
        hint.setPadding(0, 0, 0, dp(8));
        panel.addView(hint);

        cbAe = check("ISO / obturacion manual");
        panel.addView(cbAe);
        sbIso = slider("ISO", 1000, 0, p -> "ISO " + isoFromProgress(p), p -> {
            engine.settings.iso = isoFromProgress(p);
            engine.apply();
        });
        sbShutter = slider("Obturación", 1000, 0,
                p -> CameraEngine.fmtShutter(exposureFromProgress(p)), p -> {
                    engine.settings.exposureNs = exposureFromProgress(p);
                    engine.apply();
                });
        sbEv = slider("Compensacion", 12, 6,
                p -> String.format(Locale.US, "%+.1f EV", (evMin + p) * evStep), p -> {
                    engine.settings.evSteps = evMin + p;
                    engine.apply();
                });

        cbAf = check("Enfoque manual");
        panel.addView(cbAf);
        sbFocus = slider("Foco", 1000, 0,
                p -> CameraEngine.fmtFocus(focusFromProgress(p)), p -> {
                    engine.settings.focusDiopters = focusFromProgress(p);
                    engine.apply();
                });

        cbWb = check("Balance de blancos manual");
        panel.addView(cbWb);
        sbWb = slider("Temperatura", 1000, kelvinProgress(5200), p -> kelvinFromProgress(p) + " K", p -> {
            engine.settings.kelvin = kelvinFromProgress(p);
            // mover la temperatura suelta las ganancias de "Bloquear WB": si no,
            // el valor cambia en pantalla pero el look sigue clavado
            engine.settings.useLockedGains = false;
            engine.settings.manualWb = true;
            engine.apply();
            refreshHud();
        });
        sbTint = slider("Tinte verde/magenta", 200, 100,
                p -> (p - 100 > 0 ? "+" : "") + (p - 100), p -> {
                    engine.settings.tint = (p - 100) / 100f;
                    engine.settings.useLockedGains = false;
                    engine.settings.manualWb = true;
                    engine.apply();
                    refreshHud();
                });

        // umbrales de las ayudas de exposicion/enfoque
        slider("Cebra (IRE)", 1000, zebraProgress(),
                p -> Math.round(zebraLumaFromProgress(p) * 100f / 255f) + " IRE", p -> {
                    zebraLuma = zebraLumaFromProgress(p);
                });
        slider("Peaking", 1000, peakProgress(),
                p -> String.valueOf(peakEdgeFromProgress(p)), p -> {
                    peakEdge = peakEdgeFromProgress(p);
                });

        sbZoom = slider("Zoom", 1000, 0,
                p -> {
                    float z = 1f + (zoomMax - 1f) * p / 1000f;
                    int d = engine == null ? 0 : engine.detailWidthAt(z);
                    return d > 0 ? String.format(Locale.US, "%.2fx · %d px", z, d)
                            : String.format(Locale.US, "%.2fx", z);
                }, p -> {
                    // en vivo y suave: el recorte sigue el dedo, sin saltos al soltar
                    engine.setZoomLive(1f + (zoomMax - 1f) * p / 1000f);
                    updateZoomLabel();
                });

        cbOis = check("Estabilizacion optica (OIS)");
        panel.addView(cbOis);

        TextView vTitle = new TextView(this);
        vTitle.setText("VÍDEO");
        vTitle.setTextColor(ACCENT);
        vTitle.setTextSize(12);
        vTitle.setPadding(0, dp(10), 0, dp(2));
        panel.addView(vTitle);

        cbEis = check("Estabilizacion electronica (EIS)");
        panel.addView(cbEis);

        cbGyro = check("Grabar giroscopio (Gyroflow)");
        cbGyro.setChecked(true);
        panel.addView(cbGyro);

        btnBlock = pill(blockLabel());
        btnBlock.setOnClickListener(v -> cycleBlock());
        panel.addView(btnBlock);

        // Resolucion, fps, girar preview y llenar pantalla: solo en la
        // hoja de ajustes (Formato/Apariencia), no duplicados aqui

        resText = new TextView(this);
        resText.setTextColor(0xFF9E9E9E);
        resText.setTextSize(10);
        resText.setPadding(0, dp(8), 0, dp(8));
        panel.addView(resText);

        Button close = pill("CERRAR");
        close.setOnClickListener(v -> toggleQuickSheet());
        panel.addView(close);

        cbAe.setOnCheckedChangeListener((b, c) -> {
            engine.settings.manualAe = c;
            updateEnabled();
            engine.apply();
        });
        cbAf.setOnCheckedChangeListener((b, c) -> {
            engine.settings.afMode = c ? CameraEngine.AF_MANUAL : CameraEngine.AF_CONTINUOUS;
            if (!c && "focus".equals(activeCtl)) closeCtlStrip();
            updateEnabled();
            engine.apply();
        });
        cbWb.setOnCheckedChangeListener((b, c) -> {
            engine.settings.manualWb = c;
            if (!c) engine.settings.gradingFlat = false;
            updateEnabled();
            engine.apply();
        });
        cbOis.setOnCheckedChangeListener((b, c) -> {
            engine.settings.ois = c;
            engine.apply();
        });
        cbEis.setOnCheckedChangeListener((b, c) -> {
            engine.settings.eis = c;
            engine.apply();
            if (engine.isRecording()) engine.apply(); // se aplica en el siguiente request
        });
        cbGyro.setOnCheckedChangeListener((b, c) -> engine.settings.recordGyro = c);
    }

    // ------------------------------------------------------------------ interfaz a medida

    private boolean uiShow(String key) {
        return getPreferences(MODE_PRIVATE).getBoolean(key, true);
    }

    private void applyUiVisibility() {
        if (btnRailFocus != null) btnRailFocus.setVisibility(uiShow("ui_af") ? View.VISIBLE : View.GONE);
        if (btnRailEv != null) btnRailEv.setVisibility(uiShow("ui_ev") ? View.VISIBLE : View.GONE);
        if (btnRailZebra != null) btnRailZebra.setVisibility(uiShow("ui_zeb") ? View.VISIBLE : View.GONE);

        // LUZ la manda refreshHud (sin flash no se muestra): aqui solo el arranque
        if (btnRailFlash != null) btnRailFlash.setVisibility(uiShow("ui_luz") ? View.VISIBLE : View.GONE);
        if (vTint != null && vTint.getParent() instanceof View) {
            ((View) vTint.getParent()).setVisibility(uiShow("ui_tint") ? View.VISIBLE : View.GONE);
        }
        if (status != null) status.setVisibility(uiShow("ui_status") ? View.VISIBLE : View.GONE);
        if (vBat != null) vBat.setVisibility(uiShow("ui_bat") ? View.VISIBLE : View.GONE);
    }

    private CheckBox uiCheck(String label, String key, View... targets) {
        CheckBox cb = check(label);
        cb.setChecked(uiShow(key));
        cb.setOnCheckedChangeListener((b, c) -> {
            for (View t : targets) {
                if (t != null) t.setVisibility(c ? View.VISIBLE : View.GONE);
            }
            if ("ui_luz".equals(key)) refreshHud();
            getPreferences(MODE_PRIVATE).edit().putBoolean(key, c).apply();
        });
        return cb;
    }

    private CheckBox check(String text) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(0xFFEDEDED);
        cb.setTextSize(12);
        cb.setPadding(0, dp(4), 0, dp(2));
        return cb;
    }

    private SeekBar slider(String name, int max, int progress, Fmt fmt, IntConsumer onChange) {
        TextView tv = new TextView(this);
        tv.setTextColor(0xFFDDDDDD);
        tv.setTextSize(11);
        tv.setText(name + ": " + fmt.f(progress));
        panel.addView(tv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(progress);
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sb.setPadding(dp(2), 0, dp(2), 0);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                tv.setText(name + ": " + fmt.f(p));
                if (fromUser) onChange.accept(p);
            }

            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        panel.addView(sb);
        return sb;
    }

    // ------------------------------------------------------------------ mapeos

    private int isoFromProgress(int p) {
        double v = isoMin * Math.pow((double) isoMax / isoMin, p / 1000.0);
        return (int) Math.round(Math.max(isoMin, Math.min(isoMax, v)));
    }

    private int progressFromIso(int iso) {
        double v = Math.log((double) Math.max(isoMin, iso) / isoMin) / Math.log((double) isoMax / isoMin);
        return (int) Math.round(Math.max(0, Math.min(1, v)) * 1000);
    }

    private long exposureFromProgress(int p) {
        double min = Math.max(1, expMinNs);
        double max = Math.max(min + 1, expMaxNs);
        double v = min * Math.pow(max / min, p / 1000.0);
        return (long) Math.max(expMinNs, Math.min(expMaxNs, v));
    }

    private int progressFromExposure(long ns) {
        double min = Math.max(1, expMinNs);
        double max = Math.max(min + 1, expMaxNs);
        double v = Math.log((double) Math.max(min, ns) / min) / Math.log(max / min);
        return (int) Math.round(Math.max(0, Math.min(1, v)) * 1000);
    }

    private float focusFromProgress(int p) {
        return focusMax * p / 1000f;
    }

    private int progressFromFocus(float diopters) {
        if (focusMax <= 0f) return 0;
        return (int) Math.round(Math.max(0, Math.min(1, diopters / focusMax)) * 1000f);
    }

    private int kelvinFromProgress(int p) {
        return Math.round(kelvinMin + (kelvinMax - kelvinMin) * p / 1000f);
    }

    private int kelvinProgress(int kelvin) {
        if (kelvinMax <= kelvinMin) return 0;
        return Math.round((kelvin - kelvinMin) * 1000f / (kelvinMax - kelvinMin));
    }

    // ------------------------------------------------------------------ camara

    @Override
    public void onReady(CameraEngine e) {
        if (!uiInit) {
            uiInit = true;
            initControls();
        }
        restoreSetup();
        // sin bloqueo de WB al arrancar: se fija al grabar (lockWbForTake)
        // por defecto se graba en 4K 16:9 con los fps guardados
        e.setVideoSize(e.pickVideoSize(want4k, e.settings.videoFps, openGate));
        preview.setPreviewSize(e.getPreviewSize());
        syncDeviceRotation();
        applyPreviewRotation();
        status.setText(summaryLine());
        refreshHud();
        if (!videoMode) setVideoMode(true);
        if (autoProbe) {
            autoProbe = false;
            ui.postDelayed(() -> {
                infoText.setText("Sonda en curso: 7 pasos, ~10 s.");
                infoScroll.setVisibility(View.VISIBLE);
                e.probe();
            }, 1200);
        }
        if (videoTestSec > 0) {
            final int secs = videoTestSec;
            videoTestSec = 0;
            testStopSec = secs;
            ui.postDelayed(() -> {
                if (testFps > 0) {
                    engine.settings.videoFps = testFps;
                    want4k = test4k;
                    engine.setVideoSize(engine.pickVideoSize(want4k, testFps));
                }
                setVideoMode(true);
                engine.startRecording();
            }, 1500);
        }
        if (photoTest > 0) {
            photoTest = 0;
            ui.postDelayed(() -> engine.capture(), 2500);
        }
    }

    private void applyPreviewRotation() {
        if (engine == null || preview == null) return;
        preview.setPreviewSize(engine.getPreviewSize());
        preview.setHalQuarter(engine.getSensorOrientation() % 180 != 0);
        preview.setMirror(engine.isFrontCamera());
        int r = previewRotationNow();
        preview.setPreviewRotation(r);
        updateHudOrientation();
        if (overlay != null) {
            int hudH = hudTopBar != null && hudTopBar.getHeight() > 0
                    ? hudTopBar.getHeight() : dp(96);
            overlay.setPipTop(hudH + dp(4));
        }
        android.util.Log.i("CamFerL", "preview: display="
                + (getWindowManager().getDefaultDisplay().getRotation() * 90)
                + " sensor=" + engine.getSensorOrientation()
                + " size=" + engine.getPreviewSize()
                + " offset=" + protoffNow() + " aplicado=" + r);
    }

    /**
     * En vertical no cabe todo el HUD: se ocultan las celdas menos criticas
     * para que no se solapen con el timecode ni con la rail de la derecha.
     */
    private void updateHudOrientation() {
        boolean portrait = preview != null && preview.getHeight() > preview.getWidth();
        if (status != null) {
            status.setVisibility(portrait || !uiShow("ui_status") ? View.GONE : View.VISIBLE);
        }
        if (vTint != null) {
            View c = (View) vTint.getParent();
            if (c != null) {
                c.setVisibility(portrait || !uiShow("ui_tint") ? View.GONE : View.VISIBLE);
            }
        }
        if (vShut != null) {
            View c = (View) vShut.getParent();
            if (c != null) c.setVisibility(portrait ? View.GONE : View.VISIBLE);
        }
        if (vTimecode != null) vTimecode.setTextSize(portrait ? 14 : 17);
        applyPortraitControls(portrait);
        updatePanelLayout(portrait);
        // el timecode pasa a la segunda linea cuando la pantalla es estrecha
        if (tcRowPortrait != null && hudRow != null && tcWrapBox != null) {
            tcRowPortrait.setVisibility(portrait ? View.VISIBLE : View.GONE);
            ViewGroup target = portrait ? tcRowPortrait : hudRow;
            if (tcWrapBox.getParent() != target) {
                ((ViewGroup) tcWrapBox.getParent()).removeView(tcWrapBox);
                target.addView(tcWrapBox, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
        // En vertical la barra ocupa todo el ancho (antes dejaba un hueco a la
        // derecha donde iba la rail) y la bateria y el badge pasan a la linea
        // del timecode: en una sola fila no cabian y se cortaban.
        if (hudTopLp != null && hudTop != null) {
            hudTopLp.rightMargin = portrait ? 0 : dp(68);
            hudTop.setLayoutParams(hudTopLp);
        }
        if (tcRowPortrait != null && hudRow != null) {
            ViewGroup extraTarget = portrait ? tcRowPortrait : hudRow;
            View[] extras = {vBat, vBadgeWrap};
            for (View v : extras) {
                if (v == null || v.getParent() == extraTarget) continue;
                detach(v);
                extraTarget.addView(v, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
    }

    /**
     * Los margenes del panel manual estaban pensados para vertical (no tapar el
     * HUD ni la botonera de abajo) y en horizontal lo dejaban en ~190 dp de
     * alto: el contenido se dibujaba fuera de su area, asi que temperatura y
     * tinte no se podian tocar. En horizontal ocupa casi toda la altura y se
     * aparta de la columna de botones de la derecha.
     */
    private void updatePanelLayout(boolean portrait) {
        if (panelScroll == null || panelLp == null) return;
        panelLp.topMargin = dp(portrait ? 52 : 8);
        panelLp.bottomMargin = dp(portrait ? 140 : 8);
        panelLp.rightMargin = portrait ? 0 : dp(74);
        panelScroll.setLayoutParams(panelLp);
        // La hoja de ajustes es 320 dp + margen de la rail (76 dp): en
        // vertical (pantalla de ~384 dp) se salia por la izquierda.
        if (sheetLp != null && quickSheet != null) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int availDp = (int) (dm.widthPixels / dm.density);
            sheetLp.width = dp(Math.min(320, availDp - 16));
            sheetLp.rightMargin = dp(portrait ? 8 : 76);
            sheetLp.leftMargin = dp(portrait ? 8 : 0);
            sheetLp.bottomMargin = dp(12) + navBottomPx;
            quickSheet.setLayoutParams(sheetLp);
        }
    }

    /**
     * En vertical el boton de grabar baja al centro-abajo y la barra de ajuste
     * se coloca encima, a todo el ancho: la columna de la derecha se queda
     * solo con los botones que no son disparo.
     */
    private LinearLayout.LayoutParams railButtonLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(44));
        lp.setMargins(0, dp(3), 0, dp(3));
        return lp;
    }

    /** Saca la vista de su padre sea cual sea (rail, fila o barra). */
    private void detach(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) {
            ((ViewGroup) v.getParent()).removeView(v);
        }
    }

    /**
     * En vertical el disparo y todos los botones van a la barra de abajo
     * (disparo centrado, resto en fila). En horizontal se reconstruye la
     * columna de la derecha tal cual, para que nada quede recortado.
     */
    private void applyPortraitControls(boolean portrait) {
        if (rootView == null || railBox == null || btnShoot == null || bottomBar == null) return;
        portraitUi = portrait;
        if (portrait) {
            Button[] row = {btnRailFocus, btnRailEv, btnRailZebra, btnRailFlash, btnRailGear, btnRailVideos};
            btnRow.removeAllViews();
            for (Button b : row) {
                detach(b);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
                lp.setMargins(dp(2), 0, dp(2), 0);
                btnRow.addView(b, lp);
            }
            detach(btnShoot);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(66), dp(66));
            slp.setMargins(0, dp(6), 0, 0);
            bottomBar.addView(btnShoot, slp);
            bottomBar.setVisibility(View.VISIBLE);
            railBox.setVisibility(View.GONE);
        } else {
            railBox.setVisibility(View.VISIBLE);
            bottomBar.setVisibility(View.GONE);
            detach(btnShoot);
            btnRow.removeAllViews();
            railBox.removeAllViews();
            railBox.addView(btnRailFocus, railButtonLp());
            railBox.addView(btnRailEv, railButtonLp());
            railBox.addView(btnRailZebra, railButtonLp());
            railBox.addView(btnRailFlash, railButtonLp());
            railBox.addView(railSp1, new LinearLayout.LayoutParams(1, 0, 1f));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(56), dp(56));
            slp.setMargins(dp(8), 0, dp(2), 0);
            railBox.addView(btnShoot, slp);
            railBox.addView(railSp2, new LinearLayout.LayoutParams(1, 0, 1f));
            railBox.addView(btnRailGear, railButtonLp());
            railBox.addView(btnRailVideos, railButtonLp());
        }
        if (ctlLp != null) {
            ctlLp.leftMargin = dp(portrait ? 8 : 12);
            ctlLp.rightMargin = dp(portrait ? 8 : 80);
            ctlLp.bottomMargin = dp(portrait ? 152 : 10) + navBottomPx;
            // en horizontal la tira abraza su contenido; en vertical ocupa
            // lo que hay y el slider se estira con peso
            ctlLp.width = portrait ? ViewGroup.LayoutParams.MATCH_PARENT
                    : ViewGroup.LayoutParams.WRAP_CONTENT;
            ctlStrip.setLayoutParams(ctlLp);
            if (sbCtl != null) {
                sbCtl.setLayoutParams(portrait
                        ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        : new LinearLayout.LayoutParams(dp(230),
                                ViewGroup.LayoutParams.WRAP_CONTENT, 0f));
            }
        }
    }

    /**
     * Fija la interfaz en el modo en el que se empezo a grabar: mientras
     * dura la toma, girar el movil no cambia ni el preview ni los paneles.
     */
    private void lockOrientation(boolean lock) {
        if (forcedRot >= 0) return;
        // con el giro fijo mandan los ajustes, no la grabacion
        if (orientLock != 0) return;
        if (lock) {
            int r = getWindowManager().getDefaultDisplay().getRotation();
            int o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            if (r == android.view.Surface.ROTATION_90) o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            else if (r == android.view.Surface.ROTATION_270) o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
            else if (r == android.view.Surface.ROTATION_180) o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT;
            setRequestedOrientation(o);
        } else {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        }
    }

    /**
     * Giro fijo: con el movil de pie en un tripode mirando al suelo el sensor
     * de orientacion no sirve de nada (incluso se pelea consigo mismo y la
     * pantalla salta). En horizontal fija la app no rota aunque el telefono
     * este vertical, y el video sale horizontal.
     */
    private void applyOrientationLock(boolean refit) {
        if (forcedRot >= 0) return;
        int o;
        if (orientLock == 1) o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        else if (orientLock == 2) o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        else o = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
        setRequestedOrientation(o);
        if (refit) {
            ui.postDelayed(() -> {
                syncDeviceRotation();
                applyPreviewRotation();
            }, 250);
        }
    }

    /**
     * Candadito de una celda del HUD. ISO y SHUTTER comparten la exposicion
     * (se fijan en el valor que el AE acaba de medir) y WB y TINT comparten el
     * balance. En FPS y LENS solo evita que el toque cambie el valor.
     */
    private void toggleLock(String tag) {
        if (engine == null) return;
        switch (tag) {
            case "ISO":
            case "SHUTTER":
                if (engine.settings.manualAe) {
                    engine.unlockExposure();
                    aeLocked = false;
                    toast("ISO y obturador en auto");
                } else if (engine.lockExposure()) {
                    aeLocked = true;
                    toast("ISO y obturador bloqueados");
                } else {
                    toast("AE: aun sin medida");
                }
                break;
            case "WB":
            case "TINT":
                if (engine.settings.manualWb) {
                    engine.settings.gradingFlat = false;
                    engine.unlockWhiteBalance();
                    wbLocked = false;
                    toast("WB y tinte en auto");
                } else if (engine.lockWhiteBalance()) {
                    wbLocked = true;
                    toast("WB y tinte bloqueados");
                } else {
                    toast("WB: aun sin medida");
                }
                break;
            case "FPS":
                fpsLocked = !fpsLocked;
                toast(fpsLocked ? "FPS bloqueado" : "FPS libre");
                break;
            case "LENS":
                lensLocked = !lensLocked;
                toast(lensLocked ? "Lente bloqueada" : "Lente libre");
                break;
            default:
                break;
        }
        refreshHud();
    }

    /** Pinta los candaditos segun el estado real del motor. */
    private void refreshLocks() {
        if (engine == null) return;
        boolean ae = engine.settings.manualAe;
        boolean wb = engine.settings.manualWb;
        setLockIcon("ISO", ae);
        setLockIcon("SHUTTER", ae);
        setLockIcon("WB", wb);
        setLockIcon("TINT", wb);
        setLockIcon("FPS", fpsLocked);
        setLockIcon("LENS", lensLocked);
    }

    private void setLockIcon(String tag, boolean locked) {
        TextView v = lockIcons.get(tag);
        if (v == null) return;
        v.setTextColor(locked ? ACCENT : 0x44FFFFFF);
    }

    /**
     * Rotacion que se manda al motor para el video. Con el giro fijo manda la
     * pantalla; en automatico, el sensor (con el mismo filtro que el preview).
     */
    private void syncDeviceRotation() {
        if (engine == null) return;
        int rot;
        if (orientLock != 0) {
            rot = getWindowManager().getDefaultDisplay().getRotation() * 90;
        } else {
            rot = lastDeviceRot >= 0 ? lastDeviceRot
                    : getWindowManager().getDefaultDisplay().getRotation() * 90;
        }
        engine.setDeviceRotation(rot);
    }

    /**
     * Giro EXTRA que hay que aplicar al preview.
     *
     * Medido en el A16 comparando el preview con una foto guardada por la app:
     * el HAL ya entrega el buffer girado 90 grados, asi que con el movil de pie
     * no hace falta giro ninguno (0) y con el movil tumbado hay que girarlo lo
     * mismo que gira la interfaz. El ajuste manual ("Girar preview 90") se
     * guarda por orientacion, asi girar el movil nunca lo arrastra consigo.
     *
     * Comprobado con una foto de la propia app en horizontal: con display=90
     * el giro correcto es 90 (antes se calculaba 270 y salia del reves).
     */
    private int protoffNow() {
        return protoffByRot[getWindowManager().getDefaultDisplay().getRotation()];
    }

    /** Gira el preview 90 grados solo en la orientacion actual, y lo guarda. */
    private int rotatePreviewBy90() {
        int rot = getWindowManager().getDefaultDisplay().getRotation();
        protoffByRot[rot] = (protoffByRot[rot] + 90) % 360;
        getPreferences(MODE_PRIVATE).edit()
                .putInt("preview_offset_v5_" + rot, protoffByRot[rot]).apply();
        applyPreviewRotation();
        return protoffByRot[rot];
    }

    private int previewRotationNow() {
        if (engine == null) return 0;
        int disp = getWindowManager().getDefaultDisplay().getRotation() * 90;
        return (disp + protoffNow()) % 360;
    }

    private void initControls() {
        if (engine.getIsoRange() != null) {
            isoMin = engine.getIsoRange().getLower();
            isoMax = engine.getIsoRange().getUpper();
        }
        if (engine.getExposureRange() != null) {
            expMinNs = engine.getExposureRange().getLower();
            expMaxNs = engine.getExposureRange().getUpper();
        }
        if (engine.getEvRange() != null) {
            evMin = engine.getEvRange().getLower();
            evMax = engine.getEvRange().getUpper();
        }
        focusMax = engine.getMinFocusDistance();
        zoomMax = engine.getMaxZoom();
        evStep = engine.getEvStep();

        CameraEngine.Settings s = engine.settings;
        s.iso = Math.max(isoMin, Math.min(isoMax, 100));
        s.exposureNs = engine.clampExposure(8_000_000L);
        s.focusDiopters = 0f;
        s.kelvin = 5200;
        s.tint = 0f;
        s.evSteps = (int) Math.round(-0.3 / Math.max(0.01, evStep));
        s.zoom = 1f;

        sbIso.setProgress(progressFromIso(s.iso));
        sbShutter.setProgress(progressFromExposure(s.exposureNs));
        sbEv.setMax(Math.max(1, evMax - evMin));
        sbEv.setProgress(Math.max(0, Math.min(evMax - evMin, s.evSteps - evMin)));
        sbFocus.setProgress(0);
        sbWb.setProgress(533);
        sbTint.setProgress(100);
        sbZoom.setProgress(0);

        if (!engine.hasManualSensor()) {
            cbAe.setEnabled(false);
            cbAe.setText("ISO/obturacion (el HAL no lo expone)");
        }
        if (engine.getMinFocusDistance() <= 0f) {
            cbAf.setEnabled(false);
            cbAf.setText("Enfoque manual (el HAL no lo expone)");
        }
        int[] kr = engine.getKelvinRange();
        if (kr != null) {
            kelvinMin = kr[0];
            kelvinMax = kr[1];
            sbWb.setProgress(kelvinProgress(s.kelvin));
        }
        if (engine.hasManualPost()) {
            cbWb.setText("Balance de blancos manual (ganancias)");
        } else if (kr != null) {
            cbWb.setText("Balance de blancos manual (Kelvin Samsung)");
        } else {
            cbWb.setText("Balance de blancos (presets del sitio)");
        }
        if (!engine.hasOis()) {
            cbOis.setEnabled(false);
            cbOis.setText("OIS (no soportado)");
        }

        Size j = engine.getJpegSize();
        Size r = engine.getRawSize();
        Size vs = engine.getVideoSize();
        if (btnVideoRes != null) btnVideoRes.setText(videoResLabel());
        if (btnFps != null) btnFps.setText("FPS " + engine.settings.videoFps + " · " + engine.fpsSummary(engine.settings.videoFps));
        if (!engine.hasGyro()) {
            cbGyro.setEnabled(false);
            cbGyro.setText("Grabar giroscopio (no disponible)");
        } else {
            cbGyro.setText("Grabar giroscopio · " + engine.getGyroName());
        }
        resText.setText("JPEG max: " + (j == null ? "-" : j.getWidth() + "x" + j.getHeight())
                + " RAW: " + (r == null ? "no" : r.getWidth() + "x" + r.getHeight())
                + " Vídeo: " + (vs == null ? "-" : vs.getWidth() + "x" + vs.getHeight())
                + " Nivel: " + engine.getLevelName());

        updateEnabled();
    }

    private void updateEnabled() {
        boolean ae = cbAe.isChecked();
        sbIso.setEnabled(ae);
        sbShutter.setEnabled(ae);
        sbEv.setEnabled(!ae);
        sbIso.setAlpha(ae ? 1f : 0.35f);
        sbShutter.setAlpha(ae ? 1f : 0.35f);
        sbEv.setAlpha(ae ? 0.35f : 1f);

        boolean af = cbAf.isChecked();
        sbFocus.setEnabled(af);
        sbFocus.setAlpha(af ? 1f : 0.35f);

        // con el WB bloqueado (aunque sea desde AJUSTES) se puede seguir ajustando
        boolean wb = cbWb.isChecked() || (engine != null && engine.settings.manualWb);
        sbWb.setEnabled(wb);
        sbTint.setEnabled(wb);
        sbWb.setAlpha(wb ? 1f : 0.35f);
        sbTint.setAlpha(wb ? 1f : 0.35f);
    }

    private String summaryLine() {
        if (engine.getChars() == null) return "Camara no lista";
        Size j = engine.getJpegSize();
        Size r = engine.getRawSize();
        return "ID " + engine.getCameraId() + " · " + engine.getLevelName()
                + (j == null ? "" : " · " + j.getWidth() + "x" + j.getHeight())
                + (r == null ? "" : " · RAW")
                + (engine.hasManualSensor() ? " · manual" : " · sin manual");
    }

    private void shoot() {
        if (videoMode) {
            if (engine.isRecording()) {
                engine.stopRecording();
                lockOrientation(false);
            } else {
                ensureStorageForStart();
                lockWbForTake();
                lockOrientation(true);
                nextPart = 0;
                engine.chainPart = 0;
                // el medidor de espera suelta el micro antes de que grabe el MediaRecorder
                stopIdleMeter();
                engine.startRecording();
            }
            return;
        }
        lockWbForTake();
        if (timerSec > 0) countdown(timerSec);
        else engine.capture();
    }

    private void countdown(int n) {
        if (n <= 0) {
            status.setText(engine.settingsSummary());
            engine.capture();
            return;
        }
        status.setText("Disparo en " + n + "...");
        ui.postDelayed(() -> countdown(n - 1), 1000);
    }

    // ------------------------------------------------------------------ análisis (cebras/peaking/histograma)

    private boolean analyzing = false;
    private Bitmap zebraBmp, peakBmp;
    // miniatura del look "cocinado" (solo con el WB fijado)
    private Bitmap pipBmp;
    private Canvas pipCanvas;
    private final Paint pipPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect pipRect = new Rect();
    private Object pipKey;
    private int pipKelvin = -1;
    private float pipTint = -99f;
    private boolean pipShown = false;
    private int[] mPx, mLum, mZebra, mPeak, mZebraOut, mPeakOut;
    private int[] mBins = new int[32];

    // el recuadro cocinado no necesita 60 fps: cada 150 ms va sobrado
    private static final int PIP_MS = 150;
    private long lastPipMs = 0;

    /**
     * El WB esta fijado a las ganancias medidas: el preview es el look RAW
     * plano y la miniatura el cocinado. Con un Kelvin a mano no aplica: ahi el
     * preview ya sale balanceado y el recuadro sobraba.
     */
    private boolean wbLookOn() {
        return engine != null && engine.settings.manualWb
                && engine.settings.useLockedGains && engine.settings.lockedGains != null;
    }

    private void startAnalyzer() {
        if (analyzing) return;
        if (!zebraOn && !peakOn && !histoOn && !wbLookOn() && !greenRef) return;
        analyzing = true;
        ui.post(analyzer);
    }

    private final java.util.concurrent.ExecutorService analyzerExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private final Runnable analyzer = new Runnable() {
        @Override
        public void run() {
            if (!zebraOn && !peakOn && !histoOn && !wbLookOn() && !greenRef) {
                analyzing = false;
                clearLookPip();
                return;
            }
            if (engine == null || preview == null) {
                analyzing = false;
                return;
            }
            Bitmap small = null;
            try {
                int vw = Math.max(1, preview.getWidth());
                int vh = Math.max(1, preview.getHeight());
                float aspect = (float) vw / vh;
                int aw = Math.max(200, Math.min(640, (int) Math.sqrt(100000f * aspect)));
                int ah = Math.max(1, Math.round(aw / aspect));
                small = preview.getViewBitmap(aw, ah);
            } catch (Exception ignored) { }
            if (small != null) {
                int w = small.getWidth();
                int h = small.getHeight();
                long nowMs = System.currentTimeMillis();
                if (wbLookOn()) {
                    if (nowMs - lastPipMs >= PIP_MS) {
                        lastPipMs = nowMs;
                        drawLookPip(small);
                    }
                } else {
                    clearLookPip();
                }
                boolean needPixels = zebraOn || peakOn || histoOn || greenRef;
                if (needPixels) {
                    final int[] px = new int[w * h];
                    small.getPixels(px, 0, w, 0, 0, w, h);
                    small.recycle();
                    final int fw = w, fh = h;
                    analyzerExec.execute(() -> computeMasks(px, fw, fh));
                } else {
                    small.recycle();
                }
            }
            ui.postDelayed(this, 40);
        }
    };

    /** Calculo de mascaras en segundo plano (nunca en el hilo de la interfaz). */
    private void computeMasks(int[] px, int w, int h) {
        int n = w * h;
        int[] lum = new int[n];
        int[] bins = new int[32];
        for (int i = 0; i < n; i++) {
            int c = px[i];
            int l = (((c >> 16) & 255) * 299 + ((c >> 8) & 255) * 587 + (c & 255) * 114) / 1000;
            lum[i] = l;
            bins[Math.min(31, l * 32 / 256)]++;
        }
        mPx = px;
        mLum = lum;
        if (greenRef) measureGreen(w, h);

        Bitmap zebraOutBmp = null, peakOutBmp = null;
        int[] histoScaled = null;
        if (zebraOn) {
            int[] out = new int[n];
            for (int y = 1; y < h - 1; y++) {
                int base = y * w;
                for (int x = 1; x < w - 1; x++) {
                    int i = base + x;
                    if (lum[i] < zebraLuma) continue;
                    int vecinos = 0;
                    if (lum[i - w - 1] >= zebraLuma) vecinos++;
                    if (lum[i - w] >= zebraLuma) vecinos++;
                    if (lum[i - w + 1] >= zebraLuma) vecinos++;
                    if (lum[i - 1] >= zebraLuma) vecinos++;
                    if (lum[i + 1] >= zebraLuma) vecinos++;
                    if (lum[i + w - 1] >= zebraLuma) vecinos++;
                    if (lum[i + w] >= zebraLuma) vecinos++;
                    if (lum[i + w + 1] >= zebraLuma) vecinos++;
                    if (vecinos >= 3) out[i] = 0xFFFFFFFF;
                }
            }
            zebraOutBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            zebraOutBmp.setPixels(out, 0, w, 0, 0, w, h);
        }
        if (peakOn) {
            int[] out = new int[n];
            for (int y = 1; y < h - 1; y++) {
                int base = y * w;
                for (int x = 1; x < w - 1; x++) {
                    int i = base + x;
                    int gx = Math.abs(lum[i + 1] - lum[i - 1]);
                    int gy = Math.abs(lum[i + w] - lum[i - w]);
                    if (gx + gy > peakEdge) out[i] = 0xFF37E06A;
                }
            }
            peakOutBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            peakOutBmp.setPixels(out, 0, w, 0, 0, w, h);
        }
        if (histoOn) {
            int max = 1;
            for (int v : bins) max = Math.max(max, v);
            histoScaled = new int[bins.length];
            for (int i = 0; i < bins.length; i++) {
                histoScaled[i] = Math.round(bins[i] * 100f / max);
            }
        }
        final Bitmap zBmp = zebraOutBmp, pBmp = peakOutBmp;
        final int[] histo = histoScaled;
        ui.post(() -> {
            if (overlay == null) return;
            if (zebraOn && zBmp != null) overlay.setZebraMask(zBmp);
            if (peakOn && pBmp != null) overlay.setPeakMask(pBmp);
            if (histoOn && histo != null) overlay.setHistogram(histo);
        });
    }

    private void clearLookPip() {
        if (!pipShown) return;
        pipShown = false;
        if (overlay != null) overlay.setLookPip(null);
    }

    /**
     * Copia pequena del preview con el look "cocinado". Como solo hay una
     * camara no se puede tener un AWB real en paralelo: aqui se deshacen las
     * ganancias fijas del WB y se sube un poco la saturacion, que es lo que se
     * pierde con el look plano tipo RAW. Es una referencia rapida del color.
     */
    private void drawLookPip(Bitmap src) {
        if (src == null || overlay == null || engine == null) return;
        int pw = 224;
        int ph = Math.max(2, Math.round(pw * (float) src.getHeight() / src.getWidth()));
        if (pipBmp == null || pipBmp.getWidth() != pw || pipBmp.getHeight() != ph) {
            pipBmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
            pipCanvas = new Canvas(pipBmp);
        }
        CameraEngine.Settings s = engine.settings;
        if (pipKey != s.lockedGains || pipKelvin != s.kelvin || pipTint != s.tint) {
            pipKey = s.lockedGains;
            pipKelvin = s.kelvin;
            pipTint = s.tint;
            pipPaint.setColorFilter(new ColorMatrixColorFilter(cookMatrix(s)));
        }
        pipRect.set(0, 0, pw, ph);
        pipCanvas.drawBitmap(src, null, pipRect, pipPaint);
        // la etiqueta dice el WB con el que estas grabando (el Kelvin que reporta
        // el HAL; si no lo expone, al menos avisa de que esta bloqueado)
        int realK = engine.currentKelvin();
        String label = realK > 0
                ? String.format(Locale.US, "COCINADO %dK %+.0f", realK, s.tint * 100f)
                : String.format(Locale.US, "COCINADO LOCK %+.0f", s.tint * 100f);
        overlay.setLookPip(pipBmp, label);
        pipShown = true;
    }

    /**
     * Look "cocinado" de referencia: el WB ya esta balanceado por las ganancias
     * fijas, lo que se pierde con el color plano (matriz de color identidad) es
     * saturacion, asi que aqui se devuelve. No toca las ganancias: dividirlas
     * otra vez metia un tono verde en la miniatura.
     */
    private ColorMatrix cookMatrix(CameraEngine.Settings s) {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(1.45f);
        return m;
    }

    // ------------------------------------------------------------------ umbrales de las ayudas

    private int zebraLumaFromProgress(int p) {
        return Math.round(200f + 54f * Math.max(0, Math.min(1000, p)) / 1000f);
    }

    private int zebraProgress() {
        return Math.round(Math.max(0f, Math.min(1f, (zebraLuma - 200f) / 54f)) * 1000f);
    }

    private int peakEdgeFromProgress(int p) {
        return Math.round(20f + 120f * Math.max(0, Math.min(1000, p)) / 1000f);
    }

    private int peakProgress() {
        return Math.round(Math.max(0f, Math.min(1f, (peakEdge - 20f) / 120f)) * 1000f);
    }

    // ------------------------------------------------------------------ cuentagotas de WB

    /**
     * Toma una caja pequena alrededor del toque y calcula cuanto hay que
     * corregir las ganancias para que ese punto quede neutro. Es el equivalente
     * a apuntar con el cuentagotas: con fondo verde o una pared de color, el
     * lock de toda la escena se va y este no.
     */
    private void sampleWhiteBalance(float nx, float ny) {
        if (engine == null || preview == null) return;
        int vw = Math.max(1, preview.getWidth());
        int vh = Math.max(1, preview.getHeight());
        Bitmap b = null;
        try {
            b = preview.getViewBitmap(240, Math.max(2, Math.round(240f * vh / vw)));
        } catch (Exception ignored) { }
        if (b == null) {
            toast("Cuentagotas: sin imagen, prueba otra vez");
            return;
        }
        int w = b.getWidth(), h = b.getHeight();
        int cx = Math.round(Math.max(0f, Math.min(1f, nx)) * (w - 1));
        int cy = Math.round(Math.max(0f, Math.min(1f, ny)) * (h - 1));
        int rad = Math.max(3, Math.round(Math.min(w, h) * 0.04f));
        long sr = 0, sg = 0, sb = 0;
        int n = 0;
        for (int y = Math.max(0, cy - rad); y <= Math.min(h - 1, cy + rad); y++) {
            for (int x = Math.max(0, cx - rad); x <= Math.min(w - 1, cx + rad); x++) {
                int c = b.getPixel(x, y);
                sr += (c >> 16) & 255;
                sg += (c >> 8) & 255;
                sb += c & 255;
                n++;
            }
        }
        b.recycle();
        if (n == 0) return;
        float ar = sr / (float) n, ag = sg / (float) n, ab = sb / (float) n;
        if (ar < 8 || ag < 8 || ab < 8) {
            toast("Zona demasiado oscura para medir");
            return;
        }
        RggbChannelVector g = engine.currentGains();
        if (g == null) {
            toast("Cuentagotas: la camara aun no mide");
            return;
        }
        // para que ese punto salga neutro: R y B se compensan contra el verde
        float kr = ag / ar, kb = ag / ab;
        RggbChannelVector ng = new RggbChannelVector(
                Math.max(0.2f, Math.min(5f, g.getRed() * kr)),
                g.getGreenEven(),
                g.getGreenOdd(),
                Math.max(0.2f, Math.min(5f, g.getBlue() * kb)));
        engine.lockWhiteBalanceTo(ng);
        wbLocked = true;
        startAnalyzer();
        refreshHud();
        toast(String.format(Locale.US, "WB tomado del punto · R%.0f G%.0f B%.0f", ar, ag, ab));
    }

    // ------------------------------------------------------------------ referencia de verde

    /**
     * Mide el verde de una caja central: ratio G/((R+B)/2) y desviacion sobre la
     * primera medida. Un croma limpio necesita que ese verde no cambie de toma.
     */
    private void measureGreen(int w, int h) {
        int x0 = Math.round(w * 0.40f), x1 = Math.round(w * 0.60f);
        int y0 = Math.round(h * 0.30f), y1 = Math.round(h * 0.70f);
        long sr = 0, sg = 0, sb = 0;
        int c0 = 0;
        for (int y = y0; y < y1; y++) {
            int base = y * w;
            for (int x = x0; x < x1; x++) {
                int c = mPx[base + x];
                sr += (c >> 16) & 255;
                sg += (c >> 8) & 255;
                sb += c & 255;
                c0++;
            }
        }
        if (c0 == 0) return;
        float r = sr / (float) c0, g = sg / (float) c0, b = sb / (float) c0;
        float ratio = g / Math.max(1f, (r + b) / 2f);
        if (greenRefRatio <= 0f) greenRefRatio = ratio;
        float dev = (ratio - greenRefRatio) / greenRefRatio;
        overlay.setGreenSample(ratio, dev, Math.abs(dev) <= 0.06f);
    }

    // ------------------------------------------------------------------ ajustes entre sesiones

    private void loadSetup() {
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        setupSaved = p.getBoolean("s_saved", false);
        if (!setupSaved) return;
        // solo lo que venia activado: los extras de test manda
        zebraOn = zebraOn || p.getBoolean("s_zebra", false);
        peakOn = peakOn || p.getBoolean("s_peak", false);
        histoOn = histoOn || p.getBoolean("s_histo", false);
        pGrid = p.getBoolean("s_grid", true);
        storageTarget = p.getInt("s_store2", 1);
        blockMinutes = p.getInt("s_block2", 0);
        // Arranque siempre en el modo normal: 4K 30. Ni timelapse ni 1080p se
        // restauran, que era la sorpresa de grabar creyendo 4K y salir a 1080p.
        // Solo se respeta 24 fps si era la velocidad elegida (cine).
        want4k = true;
        openGate = false;
        timelapse = false;
        pAudio = p.getBoolean("s_audio", false);
        pGain = p.getInt("s_gain", 0);
        pSrc = p.getInt("s_asrc", android.media.MediaRecorder.AudioSource.CAMCORDER);
        pAudioBr = p.getInt("s_abr", 128_000);
        pAudioDev = p.getInt("s_adev", -1);
        preTl4k = p.getBoolean("s_pre4k", true);
        preTlGate = p.getBoolean("s_pregate", false);
        preTlFps = p.getInt("s_prefps", 30);
        levelOn = p.getBoolean("s_level", true);
        guideAspect = p.getFloat("s_guide", 0f);
        pWbManual = p.getBoolean("s_wb_manual", false);
        pWbLocked = p.getBoolean("s_wb_locked", false);
        pAeLocked = p.getBoolean("s_ae_locked", false);
        pKelvin = p.getInt("s_kelvin", 5200);
        pTint = p.getFloat("s_tint", 0f);
        pIso = p.getInt("s_iso", 100);
        pExpNs = p.getLong("s_exp", 8_000_000L);
        pFps = p.getInt("s_fps", 30) == 24 ? 24 : 30;
        pAfMode = p.getInt("s_af", CameraEngine.AF_CONTINUOUS);
        if (p.contains("s_g_r")) {
            pGains = new RggbChannelVector(p.getFloat("s_g_r", 1f),
                    p.getFloat("s_g_gr", 1f), p.getFloat("s_g_gb", 1f),
                    p.getFloat("s_g_b", 1f));
        }
    }

    private void saveSetup() {
        // antes de que la camara este lista engine.settings aun tiene los
        // valores por defecto: guardarlos pisaria lo que el usuario tenia
        if (engine == null || !uiInit) return;
        CameraEngine.Settings s = engine.settings;
        android.content.SharedPreferences.Editor e = getPreferences(MODE_PRIVATE).edit();
        e.putBoolean("s_saved", true);
        e.putBoolean("s_wb_manual", s.manualWb);
        e.putBoolean("s_wb_locked", s.manualWb && s.useLockedGains && s.lockedGains != null);
        if (s.lockedGains != null) {
            e.putFloat("s_g_r", s.lockedGains.getRed());
            e.putFloat("s_g_gr", s.lockedGains.getGreenEven());
            e.putFloat("s_g_gb", s.lockedGains.getGreenOdd());
            e.putFloat("s_g_b", s.lockedGains.getBlue());
        }
        e.putInt("s_kelvin", s.kelvin);
        e.putFloat("s_tint", s.tint);
        e.putBoolean("s_ae_locked", s.manualAe);
        e.putInt("s_iso", s.iso);
        e.putLong("s_exp", s.exposureNs);
        e.putInt("s_af", s.afMode);
        e.putInt("s_fps", s.videoFps);
        e.putBoolean("s_zebra", zebraOn);
        e.putBoolean("s_peak", peakOn);
        e.putBoolean("s_histo", histoOn);
        e.putBoolean("s_grid", overlay != null && overlay.isGrid());
        e.putBoolean("s_level", levelOn);
        e.putBoolean("s_4k", want4k);
        e.putBoolean("s_opengate", openGate);
        e.putBoolean("s_timelapse", timelapse);
        e.putBoolean("s_audio", s.recordAudio);
        e.putInt("s_gain", s.audioGainDb);
        e.putInt("s_asrc", s.audioSource);
        e.putInt("s_abr", s.audioBitrate);
        e.putInt("s_adev", s.audioDeviceId);
        e.putBoolean("s_pre4k", preTl4k);
        e.putBoolean("s_pregate", preTlGate);
        e.putInt("s_prefps", preTlFps);
        e.putFloat("s_guide", guideAspect);
        e.putInt("s_store2", storageTarget);
        e.putInt("s_block2", blockMinutes);
        e.apply();
    }

    /** Vuelca los ajustes guardados en el motor cuando la camara esta lista. */
    private void restoreSetup() {
        if (!setupSaved || engine == null) return;
        CameraEngine.Settings s = engine.settings;
        s.kelvin = pKelvin;
        s.tint = pTint;
        // Arranque siempre con WB fijo: se deja medir al AWB un momento y en
        // cuanto hay ganancias se bloquea (autoLockWbOnStart). No se reutilizan
        // las ganancias de la sesion pasada porque serian de otra luz.
        s.manualWb = false;
        s.lockedGains = null;
        s.useLockedGains = false;
        s.gradingFlat = false;
        s.manualAe = pAeLocked;
        s.iso = pIso;
        s.exposureNs = pExpNs;
        s.afMode = pAfMode;
        s.videoFps = pFps;
        s.recordAudio = pAudio;
        s.audioGainDb = pGain;
        s.audioSource = pSrc;
        s.audioBitrate = (pAudioBr >= 64_000 && pAudioBr <= 320_000) ? pAudioBr : 128_000;
        // el micro elegido solo vale si sigue conectado (los ids cambian al reconectar)
        int devId = pAudioDev;
        if (devId >= 0 && AudioInputs.findById(this, devId) == null) devId = -1;
        s.audioDeviceId = devId;
        pAudioDev = devId;
        s.storageTarget = storageTarget;
        s.blockMinutes = blockMinutes;
        wbLocked = s.manualWb && s.useLockedGains;
        aeLocked = pAeLocked;
        engine.setVideoSize(engine.pickVideoSize(want4k, pFps, openGate));
        if (overlay != null) {
            overlay.setGrid(pGrid);
            overlay.setLevelEnabled(levelOn);
            updateGyroLevelRegistration();
            overlay.setGuideAspect(guideAspect);
        }
        engine.apply();
        if (zebraOn || peakOn || histoOn || s.manualWb) startAnalyzer();
    }

    /**
     * Bloquea el WB con las ganancias que el AWB mide AHORA, al grabar:
     * dentro de la toma el color no baila y entre tomas se adapta a cada
     * luz. Bloquearlo al arrancar dejaba ganancias de interior aplicadas
     * en exterior (imagen lavada y fria frente a la camara de fabrica).
     */
    private void lockWbForTake() {
        if (engine == null) return;
        if (engine.lockWhiteBalance()) {
            wbLocked = true;
            if (cbWb != null) cbWb.setChecked(true);
            refreshHud();
        }
    }

    /**
     * Modo pantalla verde: clava color y exposicion para que el verde sea el
     * mismo en toda la toma (asi el croma se limpia igual en el fondo) y deja
     * la miniatura del look cocinado para vigilar el color.
     */
    private void greenScreenMode() {
        if (engine == null) return;
        boolean wb = engine.lockWhiteBalance();
        boolean ae = engine.lockExposure();
        wbLocked = wb;
        aeLocked = ae;
        // el foco tambien se clava: reenfocar entre tomas mueve la silueta
        engine.settings.afMode = CameraEngine.AF_INFINITY;
        engine.apply();
        // referencia del verde: avisa si cambia entre tomas
        greenRef = wb;
        greenRefRatio = 0f;
        if (!greenRef) overlay.clearGreenSample();
        if (wb) startAnalyzer();
        refreshHud();
        if (wb && ae) toast("Pantalla verde: WB, exposicion y foco fijos");
        else if (wb) toast("Pantalla verde: WB fijo, exposicion automatica");
        else toast("El HAL no dio blancos: fija el WB en el slider");
    }

    private void updateZoomLabel() {
        if (engine == null || lblZoom == null) return;
        float z = engine.settings.zoom;
        int detail = engine.detailWidthAt(z);
        String extra;
        if (detail >= 4000) extra = "4K+";
        else if (detail >= 1920) extra = "1080p real";
        else extra = "<1080p (ampliado)";
        lblZoom.setText(String.format(Locale.US, "%.1fx · %d px · %s", z, detail, extra));
        lblZoom.setTextColor(engine.losesDetailAt(z) ? 0xFFFF8A65 : 0xFFEDEDED);
    }

    // ------------------------------------------------------------------ orientaciAn fAsica

    /**
     * La interfaz sigue al telefono salvo que el giro este fijado. La lectura
     * del sensor tiene que repetirse varias veces antes de girar la pantalla:
     * con el movil casi plano en el tripode el sensor tiembla y antes la
     * interfaz (y la linea de nivel) se volvian locas.
     */
    private void setupOrientation() {
        orientationListener = new android.view.OrientationEventListener(this,
                SensorManager.SENSOR_DELAY_UI) {
            @Override
            public void onOrientationChanged(int o) {
                if (orientLock != 0) return;      // giro fijo: el sensor no manda
                if (o == ORIENTATION_UNKNOWN) return;
                int rot;
                if (o >= 315 || o < 45) rot = 0;
                else if (o < 135) rot = 270;      // telefono girado a la derecha
                else if (o < 225) rot = 180;
                else rot = 90;                    // telefono girado a la izquierda
                if (rot == lastDeviceRot) { rotHits = 0; return; }
                if (rot != pendingRot) { pendingRot = rot; rotHits = 1; return; }
                if (++rotHits < 3) return;
                rotHits = 0;
                lastDeviceRot = rot;
                if (engine != null) engine.setDeviceRotation(rot);
                applyPreviewRotation();
            }
        };
    }

    private void startOrientation() {
        if (orientationListener == null) return;
        if (orientationListener.canDetectOrientation()) orientationListener.enable();
    }

    private void stopOrientation() {
        if (orientationListener != null) orientationListener.disable();
    }

    // ------------------------------------------------------------------ nivel

    /** Gyro solo para el horizonte (filtro complementario): sin nivel, sin gyro. */
    private void updateGyroLevelRegistration() {
        if (sensors == null || levelListener == null) return;
        Sensor gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro == null) return;
        try {
            if (levelOn) {
                sensors.registerListener(levelListener, gyro, SensorManager.SENSOR_DELAY_GAME);
            } else {
                sensors.unregisterListener(levelListener, gyro);
            }
        } catch (Exception ignored) { }
    }

    private void setupLevel() {
        levelListener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                if (event.values.length < 3) return;
                if (event.sensor != null
                        && event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
                    // integra el balanceo (eje Z del telefono = normal de la
                    // pantalla); el acelerometro corregira la deriva despues.
                    // Solo alimenta la linea del preview: la grabacion no se toca.
                    long now = event.timestamp;
                    if (!Float.isNaN(gyroRollRad) && lastGyroNs > 0) {
                        double dt = (now - lastGyroNs) / 1e9;
                        if (dt > 0 && dt < 0.1) gyroRollRad += event.values[2] * dt;
                    }
                    lastGyroNs = now;
                    return;
                }
                float x = event.values[0];
                float y = event.values[1];
                float z = event.values[2];
                // el acelerometro va en ejes del telefono; pasarlos a ejes de la pantalla
                int rot = getWindowManager().getDefaultDisplay().getRotation();
                float sx, sy;
                switch (rot) {
                    case android.view.Surface.ROTATION_90:
                        sx = -y;
                        sy = x;
                        break;
                    case android.view.Surface.ROTATION_180:
                        sx = -x;
                        sy = -y;
                        break;
                    case android.view.Surface.ROTATION_270:
                        sx = y;
                        sy = -x;
                        break;
                    default:
                        sx = x;
                        sy = y;
                        break;
                }
                // si la pantalla mira al suelo (tripode cenital) la gravedad cae
                // sobre el eje Z y el horizonte no tiene direccion: se oculta la
                // linea en vez de dejarla girando sin sentido
                float g = (float) Math.sqrt(x * x + y * y + z * z);
                float horiz = (float) Math.hypot(sx, sy);
                if (g < 0.1f || horiz < 0.45f * g) {
                    tiltSmooth = Float.NaN;
                    gyroRollRad = Float.NaN;
                    lastGyroNs = 0;
                    overlay.setLevel(Float.NaN);
                    return;
                }
                float raw = (float) Math.toDegrees(Math.atan2(sx, sy));
                float rawRad = (float) Math.toRadians(raw);
                if (Float.isNaN(tiltSmooth) || Float.isNaN(gyroRollRad)) {
                    tiltSmooth = raw;
                    gyroRollRad = rawRad;
                } else {
                    // filtro complementario: el gyro pone el movimiento fino
                    // y el acelerometro corrige la deriva (tau ~0,35 s);
                    // el angulo se normaliza para no saltar en +-180
                    double dtA = lastAccelNs > 0
                            ? (event.timestamp - lastAccelNs) / 1e9 : 0.02;
                    double gain = 1 - Math.exp(-Math.max(0, dtA) / 0.35);
                    double err = rawRad - gyroRollRad;
                    while (err > Math.PI) err -= 2 * Math.PI;
                    while (err < -Math.PI) err += 2 * Math.PI;
                    gyroRollRad += err * gain;
                    tiltSmooth = (float) Math.toDegrees(gyroRollRad);
                    while (tiltSmooth > 180f) tiltSmooth -= 360f;
                    while (tiltSmooth < -180f) tiltSmooth += 360f;
                }
                lastAccelNs = event.timestamp;
                overlay.setLevel(tiltSmooth);
            }

            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
        };
    }

    // ------------------------------------------------------------------ video UI

    @Override
    public void onRecording(boolean started, int width, int height, long gyroSamples) {
        recUi = started;
        if (!started) overlay.setAudioLevel(0, false);
        if (started) {
            if (testStopSec > 0) {
                final int s = testStopSec;
                testStopSec = 0;
                ui.postDelayed(() -> engine.stopRecording(), s * 1000L);
            }
            recStartMs = System.currentTimeMillis();
            battStartMs = 0;
            beep(android.media.ToneGenerator.TONE_PROP_BEEP);
            setShootRecording(true);
            boolean withAudio = audioActive();
            status.setText("REC " + width + "x" + height
                    + (engine.hasGyro() ? " · gyro ON" : " · sin gyro"));
            // la barra del micro pasa a leer el nivel del grabador; si se graba
            // sin pista de audio se queda en rojo con "SIN AUDIO"
            stopIdleMeter();
            if (engine.settings.audioDeviceId >= 0) {
                String dn = AudioInputs.name(this, engine.settings.audioDeviceId);
                if (!dn.isEmpty()) micMeterDev = dn;
            }
            ui.removeCallbacks(micRecTick);
            if (micMeter != null) {
                if (withAudio) micMeter.setAudioLevel(0, micMeterDev);
                else micMeter.setNoAudio("SIN AUDIO");
            }
            hideAudioMenu();
            ui.post(micRecTick);
            // aviso claro al arrancar: con audio o video puro
            toast(withAudio ? "REC con AUDIO (AAC " + (engine.settings.audioBitrate / 1000) + "k)"
                            : "REC SIN AUDIO · solo imagen");
            overlay.setAudioLevel(0, withAudio);
            tick();
        } else {
            beep(android.media.ToneGenerator.TONE_PROP_ACK);
            setShootRecording(false);
            ui.removeCallbacks(micRecTick);
            if (vTimecode != null) vTimecode.setText("00:00:00:00");
            status.setText("Guardando vídeo...");
            ui.removeCallbacks(recTicker);
            // si va a encadenar otra parte (bloques) el micro sigue reservado
            if (!splitContinue) refreshMicBar();
        }
    }

    /** El boton grande: circulo blanco en espera, cuadrado rojo grabando. */
    private void setShootRecording(boolean rec) {
        // tally: marco rojo en pantalla y HUD teñido, visibles desde un lado del rig
        if (overlay != null) overlay.setRecording(rec);
        if (hudTopBar != null) hudTopBar.setBackgroundColor(rec ? 0xCC4A0D0D : 0xB8000000);
        GradientDrawable outer = new GradientDrawable();
        outer.setShape(GradientDrawable.OVAL);
        outer.setColor(0xFFFFFFFF);
        outer.setStroke(dp(3), 0xFF222222);

        if (rec) {
            GradientDrawable inner = new GradientDrawable();
            inner.setShape(GradientDrawable.RECTANGLE);
            inner.setColor(0xFFE53935);
            inner.setCornerRadius(dp(4));
            android.graphics.drawable.LayerDrawable ld =
                    new android.graphics.drawable.LayerDrawable(
                            new android.graphics.drawable.Drawable[]{outer, inner});
            ld.setLayerInset(1, dp(17), dp(17), dp(17), dp(17));
            btnShoot.setBackground(ld);
            btnShoot.setText("");
        } else {
            btnShoot.setBackground(outer);
            btnShoot.setText("REC");
            btnShoot.setTextColor(0xFFB71C1C);
            btnShoot.setTextSize(10);
        }
    }

    private final Runnable recTicker = new Runnable() {
        @Override
        public void run() {
            if (!recUi) return;
            tick();
        }
    };

    private void tick() {
        if (!recUi || engine == null) return;
        long ms = System.currentTimeMillis() - recStartMs;
        int s = (int) (ms / 1000);
        int m = s / 60;
        String t = String.format(Locale.US, "%02d:%02d", m, s % 60);
        Size vs = engine.getVideoSize();
        boolean aud = audioActive();
        status.setText("· REC " + t + " · " + (vs == null ? "" : vs.getWidth() + "x" + vs.getHeight())
                + " · queda " + freeTimeText()
                + (engine.hasGyro() ? " · gyro" : "")
                + (aud ? (" · audio " + MicTest.dbfs(engine.getAudioLevel()) + " dB") : " · sin audio"));
        if (vTimecode != null) {
            int fps = Math.max(1, engine.settings.videoFps);
            int ff = (int) ((ms * fps / 1000) % fps);
            vTimecode.setText(String.format(Locale.US, "%02d:%02d:%02d:%02d",
                    s / 3600, (s / 60) % 60, s % 60, ff));
        }
        overlay.setAudioLevel(engine.getAudioLevel(), audioActive());
        // bateria: cuanto baja por minuto grabando
        if (battStartMs == 0) {
            battStartMs = System.currentTimeMillis();
            battStartPct = batteryPct();
        } else {
            float mins = (System.currentTimeMillis() - battStartMs) / 60000f;
            if (mins >= 1f) {
                int drop = battStartPct - batteryPct();
                if (drop > 0) battRatePctMin = drop / mins;
            }
        }
        // corte por bloque de tiempo o porque el destino se queda sin espacio
        if (!splitContinue) {
            long elapsed = engine.recordingMs();
            long blockMs = engine.settings.blockMinutes * 60_000L;
            if (blockMs > 0 && elapsed >= blockMs) {
                requestSplit(false);
            } else {
                long free = engine.freeBytesTarget();
                long tmp = engine.tempSize();
                if (free > 0 && (free - tmp) < 1_000_000_000L) {
                    boolean sd = engine.settings.storageTarget == 1 && engine.sdVolumeName() != null;
                    long other = sd ? engine.freeBytesInternal() : engine.sdFreeBytes();
                    if (other > tmp + 2_000_000_000L) {
                        requestSplit(true);
                    } else {
                        toast("Sin espacio: grabacion detenida");
                        engine.stopRecording();
                    }
                }
            }
        }
        ui.postDelayed(recTicker, 250);
    }

    @Override
    public void onVideoSaved(String name, long bytes, int gyroSamples) {
        // si venia de un corte, arranca ya la siguiente parte con el mismo encuadre
        if (splitContinue && engine != null) {
            splitContinue = false;
            engine.chainPart = nextPart;
            if (resText != null) resText.setText("Parte guardada: " + name);
            engine.startRecording();
            return;
        }
        if (engine != null) engine.endChainParts();
        nextPart = 0;
        recUi = false;
        refreshMicBar();
        btnShoot.setText("REC");
        btnShoot.setTextColor(0xFFB71C1C);
        btnShoot.setTextSize(10);
        String size = bytes > 0 ? String.format(Locale.US, "%.0f MB", bytes / 1048576.0) : "";
        status.setText("Vídeo guardado · " + size
                + (gyroSamples > 0 ? " · " + gyroSamples + " muestras de gyro" : ""));
        toast("Vídeo en Movies/CamFerL" + (gyroSamples > 0 ? " · gyro en Download/CamFerL" : ""));
        resText.setText("Último vídeo: " + name + " " + size
                + (gyroSamples > 0 ? " Gyro: " + gyroSamples + " muestras (Gyroflow)" : ""));
    }

    // ------------------------------------------------------------------ listener

    @Override
    public void onError(String message) {
        status.setText("ERROR: " + message);
        toast(message);
    }

    @Override
    public void onSaved(String path, boolean raw) {
        toast((raw ? "DNG guardado" : "Foto guardada") + " en Pictures/CamFerL");
        status.setText(engine.settingsSummary());
    }

    @Override
    public void onStatus(String message) {
        status.setText(message);
    }

    @Override
    public void onProbe(String report) {
        infoText.setText(report);
        infoScroll.setVisibility(View.VISIBLE);
        status.setText(summaryLine());
    }

    // ------------------------------------------------------------------ util

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
