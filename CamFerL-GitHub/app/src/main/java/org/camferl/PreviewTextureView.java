package org.camferl;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Size;
import android.view.TextureView;

/**
 * Preview con la transformacion de Camera2 (la misma que usa Open Camera).
 *
 * rotationDegrees = giro que hay que aplicar al buffer para verlo derecho:
 *   90 -> -90 (antihorario), 270 -> +90 (horario), 180 -> media vuelta.
 *
 * Medido en el A16: el HAL entrega el buffer del preview girado 90 grados a la
 * derecha respecto al video grabado (que sale derecho), por eso el valor base
 * que manda MainActivity es 90.
 */
public class PreviewTextureView extends TextureView {

    private Size previewSize;
    private int rotationDegrees = 0;
    private boolean fillScreen = false;
    private boolean mirror = false;
    /**
     * El HAL de este movil entrega el buffer YA girado 90 grados: pintado tal
     * cual (estirado a la vista) se ve derecho, solo hay que corregir la
     * proporcion. Medido comparando el preview con una foto guardada.
     */
    private boolean halQuarter = true;

    private final Paint drawPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    public PreviewTextureView(Context c) {
        super(c);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    public void setPreviewSize(Size s) {
        previewSize = s;
        applyTransform();
    }

    public void setFillScreen(boolean fill) {
        fillScreen = fill;
        applyTransform();
    }

    /** Espejo horizontal para la camara frontal (como cualquier app de camara). */
    public void setMirror(boolean on) {
        if (mirror == on) return;
        mirror = on;
        applyTransform();
    }

    public void setPreviewRotation(int degrees) {
        rotationDegrees = ((degrees % 360) + 360) % 360;
        applyTransform();
    }

    /** Si el HAL ya gira el buffer del preview (sensor a 90/270). */
    public void setHalQuarter(boolean on) {
        halQuarter = on;
        applyTransform();
    }

    public int getPreviewRotation() {
        return rotationDegrees;
    }

    /**
     * Matriz que se le pasa a setTransform.
     *
     * La TextureView estira el buffer a toda la vista, asi que primero se
     * deshace ese estirado, luego se gira sobre el centro del buffer y por
     * ultimo se escala lo mismo en los dos ejes: la imagen sale con su
     * proporcion real y cubriendo (fill) o encajando (contain) en la vista.
     */
    private Matrix buildTransformMatrix() {
        Matrix m = new Matrix();
        if (previewSize == null) return m;
        int vw = getWidth();
        int vh = getHeight();
        if (vw == 0 || vh == 0) return m;

        float bw = previewSize.getWidth();
        float bh = previewSize.getHeight();
        // medidas de la imagen derecha tal y como la deja el HAL
        float natW = halQuarter ? bh : bw;
        float natH = halQuarter ? bw : bh;
        boolean quarter = rotationDegrees == 90 || rotationDegrees == 270;
        // medidas despues del giro extra que pedimos nosotros
        float rw = quarter ? natH : natW;
        float rh = quarter ? natW : natH;
        float scale = fillScreen
                ? Math.max(vw / rw, vh / rh)
                : Math.min(vw / rw, vh / rh);

        // 1) deshacer el estirado que hace la TextureView (buffer -> vista)
        // 2) girar sobre el centro de la imagen y escalar igual en los dos ejes
        m.postScale(natW / vw, natH / vh);
        m.postTranslate(-natW / 2f, -natH / 2f);
        m.postScale(scale, scale);
        m.postRotate(rotationDegrees == 90 ? -90f
                : rotationDegrees == 270 ? 90f
                : rotationDegrees == 180 ? 180f : 0f);
        m.postTranslate(vw / 2f, vh / 2f);
        if (mirror) {
            m.postTranslate(-vw / 2f, 0f);
            m.postScale(-1f, 1f);
            m.postTranslate(vw / 2f, 0f);
        }
        return m;
    }

    public void applyTransform() {
        if (previewSize == null) return;
        if (getWidth() == 0 || getHeight() == 0) return;
        setTransform(buildTransformMatrix());
    }

    /**
     * Copia pequena del preview YA colocada igual que en pantalla, con la
     * proporcion de la vista. La usan cebras, peaking e histograma.
     *
     * getBitmap() NO aplica la matriz de la vista en este movil: devuelve el
     * buffer del sensor tal cual, asi que se pide con la proporcion del buffer y
     * aqui se repiten las mismas cuentas que en buildTransformMatrix (estirado a
     * la imagen derecha + giro + escala de cobertura). Comprobado midiendo la
     * pantalla contra el buffer: x0.686 / y2.167.
     */
    public Bitmap getViewBitmap(int outW, int outH) {
        return getViewBitmap(outW, outH, 720);
    }

    /**
     * Igual, pero eligiendo de que tamano se copia el buffer. Para el monitor
     * conviene pedirlo al tamano de salida (1440) en vez de a 720: copiar a 720
     * y estirar era lo que dejaba la rejilla borrosa en el navegador.
     */
    public Bitmap getViewBitmap(int outW, int outH, int rawMaxW) {
        if (previewSize == null || outW < 2 || outH < 2) return null;
        int vw = getWidth();
        int vh = getHeight();
        if (vw == 0 || vh == 0) return null;

        int bw = previewSize.getWidth();
        int bh = previewSize.getHeight();

        Bitmap raw;
        try {
            int rw = Math.max(4, Math.min(Math.max(240, rawMaxW), bw));
            int rh = Math.max(2, Math.round(rw * (float) bh / bw));
            raw = getBitmap(rw, rh);
        } catch (Exception e) {
            return null;
        }
        if (raw == null) return null;

        Bitmap out = null;
        try {
            // mismas cuentas que buildTransformMatrix
            float natW = halQuarter ? bh : bw;
            float natH = halQuarter ? bw : bh;
            boolean quarter = rotationDegrees == 90 || rotationDegrees == 270;
            float outW2 = quarter ? natH : natW;
            float outH2 = quarter ? natW : natH;
            float scale = fillScreen ? Math.max(vw / outW2, vh / outH2)
                    : Math.min(vw / outW2, vh / outH2);
            float rot = rotationDegrees == 90 ? -90f
                    : rotationDegrees == 270 ? 90f
                    : rotationDegrees == 180 ? 180f : 0f;
            out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawColor(0xFF000000);
            c.scale((float) outW / vw, (float) outH / vh);
            if (mirror) {
                c.translate(vw, 0f);
                c.scale(-1f, 1f);
            }
            c.translate(vw / 2f, vh / 2f);
            c.scale(scale, scale);
            c.rotate(rot);
            // el buffer se estira a la imagen derecha, igual que en el preview
            c.drawBitmap(raw, null,
                    new RectF(-natW / 2f, -natH / 2f, natW / 2f, natH / 2f), drawPaint);
        } catch (Exception e) {
            if (out != null) out.recycle();
            out = null;
        } finally {
            raw.recycle();
        }
        return out;
    }

    public boolean isMirror() {
        return mirror;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyTransform();
    }
}
