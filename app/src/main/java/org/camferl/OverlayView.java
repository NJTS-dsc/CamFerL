package org.camferl;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.DisplayCutout;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

/**
 * Cuadricula, nivel, anillo de enfoque y ayudas de video:
 * cebras de sobreexposicion, focus peaking, histograma, guias de aspecto y
 * medidor de audio. Las mascaras vienen de un bitmap pequeno del preview.
 */
public class OverlayView extends View {

    private final Paint gridPaint = new Paint();
    private final Paint levelPaint = new Paint();
    private final Paint ringPaint = new Paint();
    private final Paint maskPaint = new Paint();
    private final Paint peakPaint = new Paint();
    private final Paint guidePaint = new Paint();
    private final Paint stripePaint = new Paint();
    private final Paint histPaint = new Paint();
    private final Paint histBg = new Paint();
    private final Paint audioPaint = new Paint();
    private final Paint audioBg = new Paint();
    private final Rect srcRect = new Rect();
    private final Paint recPaint = new Paint();
    private final Paint dimPaint = new Paint();
    private final Paint tickPaint = new Paint();
    /** Densidad de pantalla: los tamanos fijos en px salian minusculos en moviles de 3x. */
    private float dens = 1f;
    private boolean recording = false;

    private boolean grid = true;
    private boolean levelActive = false;
    private float tilt = 0f;
    private float fx = -1f, fy = -1f;
    private long focusAt = 0L;

    private Bitmap zebraMask;
    private Bitmap peakMask;
    private int maskRotation = 0;
    private int[] histo;
    private float guideAspect = 0f;   // 0 = sin guias
    private int audioLevel = 0;
    private boolean audioOn = false;
    private final RectF maskDst = new RectF();
    private final RectF guideRect = new RectF();

    // miniatura con el look "cocinado" del WB (solo con el WB fijado)
    private Bitmap lookPip;
    private String lookLabel = "COCINADO";
    private int pipTop = 0;
    private final Paint pipFramePaint = new Paint();
    private final Paint pipLabelPaint = new Paint();
    private final RectF pipDst = new RectF();
    private final Rect pipSrc = new Rect();

    // posicion y tamaño del recuadro: el desplazamiento es 0..1 dentro del
    // hueco libre, asi al girar el movil se recoloca solo
    private float pipNx = 0f, pipNy = 0f, pipScale = 1f;
    private boolean pipDragging = false, pipPinching = false;
    private float pipDownX, pipDownY, pipStartNx, pipStartNy, pipPinchStart, pipPinchScale;
    private SharedPreferences pipPrefs;

    // referencia del verde (modo pantalla verde): ratio G/(R+B)/2 del centro
    private float greenRatio = -1f, greenDev = 0f;
    private boolean greenOk = true;

    // en horizontal la camara frontal del movil ocupa un lateral: hay que
    // apartar el histograma y el medidor de audio para que no se corten
    private int safeLeft = 0, safeRight = 0, safeBottom = 0;

    private void updateSafeInsets() {
        safeLeft = 0;
        safeRight = 0;
        safeBottom = 0;
        try {
            WindowInsets wi = getRootWindowInsets();
            if (wi == null) return;
            DisplayCutout dc = wi.getDisplayCutout();
            if (dc != null) {
                safeLeft = dc.getSafeInsetLeft();
                safeRight = dc.getSafeInsetRight();
                safeBottom = dc.getSafeInsetBottom();
            }
        } catch (Exception ignored) { }
    }

    public OverlayView(Context c) {
        super(c);
        setWillNotDraw(false);
        dens = Math.max(1f, c.getResources().getDisplayMetrics().density);
        // marco rojo mientras graba: se ve desde un lateral del rig y tambien en el monitor
        recPaint.setStyle(Paint.Style.STROKE);
        recPaint.setColor(0xFFE53935);
        recPaint.setStrokeWidth(3f * dens);
        // fuera de la guia de aspecto la imagen se atenua, como en una camara de cine
        dimPaint.setStyle(Paint.Style.FILL);
        dimPaint.setColor(0x88000000);
        tickPaint.setColor(0x33FFFFFF);
        tickPaint.setStrokeWidth(Math.max(1f, dens * 0.5f));
        // mas visible que antes: al reescalar para el monitor, 1 px al 40 % se
        // perdia y la rejilla casi no se veia en el navegador
        gridPaint.setColor(0x8AFFFFFF);
        gridPaint.setStrokeWidth(Math.max(1.6f, dens * 0.9f));
        gridPaint.setStyle(Paint.Style.STROKE);
        levelPaint.setColor(0xCCFFFFFF);
        levelPaint.setStrokeWidth(2f);
        levelPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(0xFFFFB74D);
        ringPaint.setStrokeWidth(3f);
        ringPaint.setStyle(Paint.Style.STROKE);

        // peaking: bordes verdes suavizados (la mascara viene ya engordada)
        peakPaint.setStyle(Paint.Style.FILL);
        peakPaint.setColor(0xFF37E06A);
        peakPaint.setFilterBitmap(true);
        peakPaint.setAntiAlias(true);

        // mascara: silueta blanca que se recorta con las rayas
        maskPaint.setStyle(Paint.Style.FILL);
        maskPaint.setColor(0xFFFFFFFF);
        maskPaint.setFilterBitmap(true);
        maskPaint.setAntiAlias(true);

        // cebras: rayas diagonales de 3 px cada 8, dibujadas a resolucion de
        // pantalla (antes iban horneadas en la mascara pequeña y al estirarla
        // parecian motas suelas)
        buildStripeShader();

        guidePaint.setColor(0x99FFFFFF);
        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(Math.max(2f, dens * 0.8f));

        histBg.setColor(0x99000000);
        histPaint.setColor(0xFFE8E8E8);

        audioBg.setColor(0x66000000);
        audioPaint.setColor(0xFF37E06A);

        pipFramePaint.setStyle(Paint.Style.STROKE);
        pipFramePaint.setStrokeWidth(2f);
        pipFramePaint.setColor(0xCCFFFFFF);
        pipFramePaint.setAntiAlias(true);
        pipLabelPaint.setColor(0xFFFFFFFF);
        pipLabelPaint.setTextSize(9f * getResources().getDisplayMetrics().density);
        pipLabelPaint.setAntiAlias(true);

        pipPrefs = getContext().getSharedPreferences("lookpip", Context.MODE_PRIVATE);
        pipNx = pipPrefs.getFloat("nx", 0f);
        pipNy = pipPrefs.getFloat("ny", 0f);
        pipScale = pipPrefs.getFloat("scale", 1f);
    }

    /** Mide el verde de referencia que se muestra bajo el recuadro. */
    public void setGreenSample(float ratio, float dev, boolean ok) {
        greenRatio = ratio;
        greenDev = dev;
        greenOk = ok;
        invalidate();
    }

    public void clearGreenSample() {
        greenRatio = -1f;
        invalidate();
    }

    /**
     * Miniatura con el preview "cocinado" (WB AUTO) para comparar con el look
     * RAW del preview principal mientras el balance de blancos esta fijado.
     */
    public void setLookPip(Bitmap b) {
        setLookPip(b, null);
    }

    public void setLookPip(Bitmap b, String label) {
        boolean same = lookPip == b && (label == null || label.equals(lookLabel));
        lookPip = b;
        if (label != null) lookLabel = label;
        if (!same) invalidate();
    }

    /** Alto del HUD, para que la miniatura no se monte debajo de el. */
    public void setPipTop(int px) {
        pipTop = px;
        invalidate();
    }

    private void prefix() { }

    private void buildStripeShader() {
        int n = 8;
        Bitmap tile = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        int[] px = new int[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                px[y * n + x] = (((x + y) % n) < 3) ? 0xFFF03A2A : 0x00000000;
            }
        }
        tile.setPixels(px, 0, n, 0, 0, n, n);
        BitmapShader sh = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        stripePaint.setShader(sh);
        stripePaint.setStyle(Paint.Style.FILL);
        stripePaint.setXfermode(new android.graphics.PorterDuffXfermode(
                android.graphics.PorterDuff.Mode.SRC_IN));
    }

    /** Marco rojo de grabacion (tally). */
    public void setRecording(boolean on) {
        if (recording == on) return;
        recording = on;
        invalidate();
    }

    public void setGrid(boolean g) {
        grid = g;
        invalidate();
    }

    public boolean isGrid() {
        return grid;
    }

    private boolean levelWanted = true;

    public void setLevelEnabled(boolean on) {
        levelWanted = on;
        levelActive = on;
        invalidate();
    }

    public void setLevel(float t) {
        tilt = t;
        // NaN = la pantalla mira al suelo (tripode cenital): sin horizonte util
        levelActive = levelWanted && !Float.isNaN(t);
        invalidate();
    }

    public void showFocus(float x, float y) {
        fx = x;
        fy = y;
        focusAt = System.currentTimeMillis();
        invalidate();
    }

    public void clearFocus() {
        fx = -1f;
        fy = -1f;
        invalidate();
    }

    public void setZebraMask(Bitmap b) {
        zebraMask = b;
        invalidate();
    }

    public void setPeakMask(Bitmap b) {
        peakMask = b;
        invalidate();
    }

    public void setHistogram(int[] bins) {
        histo = bins;
        invalidate();
    }

    public void setGuideAspect(float a) {
        guideAspect = a;
        invalidate();
    }

    public void setAudioLevel(int level, boolean on) {
        audioLevel = level;
        audioOn = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        updateSafeInsets();

        if (zebraMask != null) {
            drawZebra(c, zebraMask);
        }
        if (peakMask != null) {
            drawMask(c, peakMask, peakPaint);
        }
        drawLookPip(c);

        if (guideAspect > 0f) {
            float viewAspect = (float) w / h;
            float gw, gh;
            if (viewAspect > guideAspect) {
                gh = h;
                gw = h * guideAspect;
            } else {
                gw = w;
                gh = w / guideAspect;
            }
            guideRect.set((w - gw) / 2f, (h - gh) / 2f, (w + gw) / 2f, (h + gh) / 2f);
            RectF r = guideRect;
            c.drawRect(0f, 0f, w, r.top, dimPaint);
            c.drawRect(0f, r.bottom, w, h, dimPaint);
            c.drawRect(0f, r.top, r.left, r.bottom, dimPaint);
            c.drawRect(r.right, r.top, w, r.bottom, dimPaint);
            c.drawRect(r, guidePaint);
        }

        if (grid) {
            for (int i = 1; i < 3; i++) {
                float x = w * i / 3f;
                float y = h * i / 3f;
                c.drawLine(x, 0, x, h, gridPaint);
                c.drawLine(0, y, w, y, gridPaint);
            }
        }

        if (levelActive && !Float.isNaN(tilt)) {
            // 0 o 180 grados = horizonte horizontal: verde y mas grueso.
            // A 180 (movil vertical derecho) antes se veia igual que inclinado.
            float off = tilt % 180f;
            if (off < 0) off += 180f;
            if (off > 90f) off = 180f - off;
            boolean leveled = off <= 1.5f;
            levelPaint.setColor(leveled ? 0xFF2ECC71 : (off <= 5f ? 0xFFFFC107 : 0xCCFFFFFF));
            levelPaint.setStrokeWidth((leveled ? 2f : 1f) * Math.max(2f, dens));
            c.save();
            c.rotate(tilt, w / 2f, h / 2f);
            float cy = h / 2f;
            c.drawLine(w * 0.30f, cy, w * 0.44f, cy, levelPaint);
            c.drawLine(w * 0.56f, cy, w * 0.70f, cy, levelPaint);
            c.restore();
            c.drawLine(w / 2f, h / 2f - 14, w / 2f, h / 2f + 14, levelPaint);
        }

        if (histo != null) {
            // 104 x 40 dp; los extremos se pintan en rojo si hay recorte de sombras o luces
            float bw = 104f * dens, bh = 40f * dens;
            float left = safeLeft + 8f * dens, top = h - bh - safeBottom - 8f * dens;
            c.drawRect(left - 3f, top - 3f, left + bw + 3f, top + bh + 3f, histBg);
            float bar = bw / histo.length;
            for (int i = 0; i < histo.length; i++) {
                float v = Math.min(1f, histo[i] / 100f);
                float bh2 = v * bh;
                boolean clip = (i == 0 || i == histo.length - 1) && v > 0.08f;
                histPaint.setColor(clip ? 0xFFFF5252 : 0xFFE8E8E8);
                c.drawRect(left + i * bar, top + bh - bh2, left + i * bar + Math.max(1f, bar - 0.6f),
                        top + bh, histPaint);
            }
            histPaint.setColor(0xFFE8E8E8);
            c.drawLine(left + bw / 3f, top, left + bw / 3f, top + bh, tickPaint);
            c.drawLine(left + 2f * bw / 3f, top, left + 2f * bw / 3f, top + bh, tickPaint);
        }

        if (audioOn) {
            float aw = 120f * dens, ah = 22f * dens;
            float left = w - aw - safeRight - 12f * dens, top = h - ah - safeBottom - 8f * dens;
            c.drawRect(left - 3f, top - 3f, left + aw + 3f, top + ah + 3f, histBg);
            float barH = 7f * dens;
            float lv = Math.min(1f, audioLevel / 24000f);
            float y1 = top + 3f * dens;
            float y2 = top + 12f * dens;
            drawAudioBar(c, left, y1, aw, barH, lv);
            drawAudioBar(c, left, y2, aw, barH, lv);
        }

        if (recording) {
            float sw = recPaint.getStrokeWidth() / 2f;
            c.drawRect(sw, sw, w - sw, h - sw, recPaint);
        }

        if (fx >= 0 && System.currentTimeMillis() - focusAt < 1600) {
            c.drawCircle(fx, fy, 30f * dens, ringPaint);
            invalidate();
        }
    }

    private void drawAudioBar(Canvas c, float left, float top, float w, float h, float lv) {
        c.drawRect(left, top, left + w, top + h, audioBg);
        float fill = w * lv;
        float gEnd = Math.min(fill, w * 0.72f);
        if (gEnd > 0) {
            audioPaint.setColor(0xFF37E06A);
            c.drawRect(left, top, left + gEnd, top + h, audioPaint);
        }
        if (fill > w * 0.72f) {
            float yEnd = Math.min(fill, w * 0.88f);
            audioPaint.setColor(0xFFFFC107);
            c.drawRect(left + w * 0.72f, top, left + yEnd, top + h, audioPaint);
        }
        if (fill > w * 0.88f) {
            audioPaint.setColor(0xFFFF3B30);
            c.drawRect(left + w * 0.88f, top, left + fill, top + h, audioPaint);
        }
    }

    /**
     * La mascara viene ya en orientacion de pantalla (getBitmap aplica la
     * transformacion del preview), asi que se estira 1:1 sobre la vista.
     */
    private void drawMask(Canvas c, Bitmap mask, Paint paint) {
        int w = getWidth(), h = getHeight();
        maskDst.set(0, 0, w, h);
        c.drawBitmap(mask, null, maskDst, paint);
    }

    /** Tamaño y hueco libre del recuadro: {ancho, alto, huecoX, huecoY}. */
    private float[] pipBox() {
        int w = getWidth(), h = getHeight();
        // el recuadro copia la forma de la miniatura: en vertical sale vertical
        // (antes iba clavado a 16:9 y la imagen se estiraba al girar el movil)
        float ratio = 9f / 16f;
        if (lookPip != null && !lookPip.isRecycled() && lookPip.getWidth() > 0) {
            ratio = lookPip.getHeight() / (float) lookPip.getWidth();
        }
        float pw = Math.max(110f, Math.min(w * 0.26f, 420f)) * pipScale;
        float ph = pw * ratio;
        // en vertical se quedaria demasiado alto: se encoge manteniendo la forma
        if (ph > h * 0.5f && ratio > 0f) {
            ph = h * 0.5f;
            pw = ph / ratio;
        }
        float areaW = Math.max(1f, w - safeLeft - safeRight - pw - 24f);
        float areaH = Math.max(1f, h - pipTop - ph - 24f);
        return new float[]{pw, ph, areaW, areaH};
    }

    private RectF pipRect() {
        float[] b = pipBox();
        float left = safeLeft + 12f + pipNx * b[2];
        float top = pipTop + 12f + pipNy * b[3];
        pipDst.set(left, top, left + b[0], top + b[1]);
        return pipDst;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    /**
     * Arrastrar el recuadro con un dedo y cambiarlo de tamaño con dos. Se
     * guarda la posicion relativa, asi que al girar el movil se recoloca.
     */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (lookPip == null || lookPip.isRecycled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!pipRect().contains(e.getX(), e.getY())) return false;
                pipDragging = true;
                pipDownX = e.getX();
                pipDownY = e.getY();
                pipStartNx = pipNx;
                pipStartNy = pipNy;
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (pipDragging && e.getPointerCount() >= 2) {
                    pipPinching = true;
                    pipPinchStart = pinchDistance(e);
                    pipPinchScale = pipScale;
                }
                return pipDragging;
            case MotionEvent.ACTION_MOVE: {
                if (!pipDragging) return false;
                if (pipPinching && e.getPointerCount() >= 2) {
                    float d = pinchDistance(e);
                    if (pipPinchStart > 1f && d > 1f) {
                        pipScale = Math.max(0.55f, Math.min(1.8f, pipPinchScale * d / pipPinchStart));
                    }
                } else {
                    float[] b = pipBox();
                    pipNx = Math.max(0f, Math.min(1f, pipStartNx + (e.getX() - pipDownX) / b[2]));
                    pipNy = Math.max(0f, Math.min(1f, pipStartNy + (e.getY() - pipDownY) / b[3]));
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!pipDragging) return false;
                performClick();
                pipDragging = false;
                pipPinching = false;
                pipPrefs.edit().putFloat("nx", pipNx).putFloat("ny", pipNy)
                        .putFloat("scale", pipScale).apply();
                return true;
            default:
                return false;
        }
    }

    private float pinchDistance(MotionEvent e) {
        if (e.getPointerCount() < 2) return 0f;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    /** Recuadro pequeno con el look cocinado, arrastrable y escalable. */
    private void drawLookPip(Canvas c) {
        if (lookPip == null || lookPip.isRecycled()) return;
        RectF r = pipRect();
        pipSrc.set(0, 0, lookPip.getWidth(), lookPip.getHeight());
        c.drawBitmap(lookPip, pipSrc, r, null);
        c.drawRect(r, pipFramePaint);

        String label = lookLabel;
        float lh = pipLabelPaint.getTextSize() + 8f;
        c.drawRect(r.left, r.bottom - lh, r.left + pipLabelPaint.measureText(label) + 10f,
                r.bottom, histBg);
        c.drawText(label, r.left + 5f, r.bottom - 7f, pipLabelPaint);

        // chip de referencia del verde, justo debajo del recuadro
        if (greenRatio > 0f) {
            String g = String.format(java.util.Locale.US, "VERDE %.2f %s%.1f%%",
                    greenRatio, greenDev >= 0f ? "+" : "", greenDev * 100f);
            float tw = pipLabelPaint.measureText(g) + 10f;
            float th = pipLabelPaint.getTextSize() + 8f;
            float gt = r.bottom + 4f;
            histBg.setColor(greenOk ? 0xCC14532D : 0xCC7F1D1D);
            c.drawRect(r.left, gt, r.left + tw, gt + th, histBg);
            c.drawText(g, r.left + 5f, gt + th - 7f, pipLabelPaint);
            histBg.setColor(0x99000000);
        }
    }

    /**
     * Silueta blanca de la mascara y encima las rayas rojas recortadas con
     * SRC_IN: las rayas quedan nitidas (1 px de pantalla) aunque la mascara
     * venga de una copia pequena del preview.
     */
    private void drawZebra(Canvas c, Bitmap mask) {
        int w = getWidth(), h = getHeight();
        int layer = c.saveLayer(0f, 0f, w, h, null);
        maskDst.set(0, 0, w, h);
        c.drawBitmap(mask, null, maskDst, maskPaint);
        c.drawRect(0f, 0f, w, h, stripePaint);
        c.restoreToCount(layer);
    }
}
