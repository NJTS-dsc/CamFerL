package org.camferl;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

/**
 * Barra de nivel del microfono del HUD (sustituye al rotulo "CamFerL"):
 * - en vivo: relleno verde/ambar/rojo segun el nivel y texto con la entrada
 *   (USB, JACK...) y los dB;
 * - sin audio (grabando sin pista de sonido o audio apagado): toda en rojo con
 *   "SIN AUDIO", para que se vea de un vistazo desde un lateral del rig.
 */
public class MicMeterView extends View {

    private static final int BG = 0xCC111111;
    private static final int STROKE = 0x55FFFFFF;
    private static final int RED_BG = 0xFFB3261E;
    private static final int RED_STROKE = 0xFFFF8A80;
    private static final int GREEN = 0xFF2ECC71;
    private static final int AMBER = 0xFFFFC107;
    private static final int RED = 0xFFFF5252;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int level = 0;
    private boolean live = false;
    private String label = "SIN AUDIO";

    public MicMeterView(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);
        textPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
        textPaint.setShadowLayer(dp(1.5f), 0, dp(0.6f), 0xE6000000);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.6f)));
    }

    /** Nivel en vivo (0-32767) con el nombre de la entrada. */
    public void setAudioLevel(int lvl, String device) {
        int l = Math.max(0, Math.min(32767, lvl));
        String txt = meterText(l, device);
        if (live && l == level && txt.equals(label)) return;
        level = l;
        label = txt;
        live = true;
        invalidate();
    }

    /** Estado sin audio: la barra entera en rojo con el aviso. */
    public void setNoAudio(String text) {
        String txt = text == null || text.isEmpty() ? "SIN AUDIO" : text;
        if (!live && txt.equals(label)) return;
        live = false;
        level = 0;
        label = txt;
        invalidate();
    }

    public boolean isLive() {
        return live;
    }

    public String getLabel() {
        return label;
    }

    /** "-18 dB" con prefijo de la entrada solo si es externa (USB, JACK, BT). */
    public static String meterText(int level, String device) {
        String db = MicTest.dbfs(level);
        String d = shortDevice(device);
        return (d.isEmpty() ? "" : d + " ") + db + " dB";
    }

    /** Etiqueta corta y legible de la entrada ("" si es el micro del movil). */
    public static String shortDevice(String device) {
        if (device == null || device.isEmpty()) return "";
        String d = device.toLowerCase(java.util.Locale.US);
        if (d.contains("sin ") || d.contains("no pude")) return "";
        if (d.contains("usb")) return "USB";
        if (d.contains("jack")) return "JACK";
        if (d.contains("bluetooth")) return "BT";
        if (d.contains("telefono") || d.contains("teléfono") || d.contains("movil")
                || d.contains("móvil") || d.contains("built-in")) return "MIC";
        return "";
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = h * 0.30f;
        rect.set(0, 0, w, h);

        if (!live) {
            bgPaint.setColor(RED_BG);
            c.drawRoundRect(rect, r, r, bgPaint);
            strokePaint.setColor(RED_STROKE);
            c.drawRoundRect(rect, r, r, strokePaint);
            textPaint.setColor(0xFFFFFFFF);
        } else {
            bgPaint.setColor(BG);
            c.drawRoundRect(rect, r, r, bgPaint);
            // nivel en dB: -54 dB (nada) .. 0 dB (saturado)
            double db = level <= 0 ? -60.0 : 20.0 * Math.log10(level / 32767.0);
            float f = (float) Math.max(0.0, Math.min(1.0, (db + 54.0) / 54.0));
            if (f > 0.005f) {
                fillPaint.setColor(db > -3.0 ? RED : db > -12.0 ? AMBER : GREEN);
                float fw = Math.max(h, w * f);
                rect.set(0, 0, Math.min(w, fw), h);
                c.save();
                c.clipRect(0, 0, Math.min(w, fw), h);
                c.drawRoundRect(new RectF(0, 0, w, h), r, r, fillPaint);
                c.restore();
                rect.set(0, 0, w, h);
            }
            strokePaint.setColor(STROKE);
            c.drawRoundRect(rect, r, r, strokePaint);
            textPaint.setColor(0xFFFFFFFF);
        }

        float ts = dp(9f);
        textPaint.setTextSize(ts);
        // encoge la letra si el texto no cabe (entradas con nombre largo)
        float tw = textPaint.measureText(label);
        if (tw > w - dp(6f) && tw > 0f) {
            ts = Math.max(dp(6f), ts * (w - dp(6f)) / tw);
            textPaint.setTextSize(ts);
        }
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float ty = h / 2f - (fm.ascent + fm.descent) / 2f;
        c.drawText(label, w / 2f, ty, textPaint);
    }
}
