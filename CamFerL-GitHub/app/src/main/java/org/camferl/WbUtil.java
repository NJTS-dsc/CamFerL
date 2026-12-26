package org.camferl;

import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.RggbChannelVector;
import android.util.Rational;

/**
 * Conversion de temperatura de color a ganancias R/G/B para Camera2.
 * Aproximacion tipo Tanner Helland; sirve como punto de partida manual.
 */
public final class WbUtil {

    private WbUtil() {}

    public static final ColorSpaceTransform IDENTITY = new ColorSpaceTransform(new Rational[]{
            new Rational(1, 1), new Rational(0, 1), new Rational(0, 1),
            new Rational(0, 1), new Rational(1, 1), new Rational(0, 1),
            new Rational(0, 1), new Rational(0, 1), new Rational(1, 1)
    });

    public static RggbChannelVector gains(int kelvin, float tint) {
        double[] rgb = kelvinToRgb(kelvin);
        double r = Math.max(1.0, rgb[0]);
        double g = Math.max(1.0, rgb[1]);
        double b = Math.max(1.0, rgb[2]);

        double gr = g / r;
        double gg = 1.0;
        double gb = g / b;

        // tint: -1 = verde, +1 = magenta (baja la ganancia del verde)
        double t = 1.0 + tint * 0.35;
        if (t < 0.25) t = 0.25;
        gg = 1.0 / t;

        double max = Math.max(gr, Math.max(gg, gb));
        if (max > 4.0) {
            gr *= 4.0 / max;
            gg *= 4.0 / max;
            gb *= 4.0 / max;
        }
        return new RggbChannelVector((float) gr, (float) gg, (float) gg, (float) gb);
    }

    private static double[] kelvinToRgb(int kelvin) {
        double t = Math.max(1000, Math.min(40000, kelvin)) / 100.0;
        double r, g, b;
        if (t <= 66) {
            r = 255;
            g = 99.4708025861 * Math.log(t) - 161.1195681661;
            b = t <= 19 ? 0 : 138.5177312231 * Math.log(t - 10) - 305.0447927307;
        } else {
            r = 329.698727446 * Math.pow(t - 60, -0.1332047592);
            g = 288.1221695283 * Math.pow(t - 60, -0.0755148492);
            b = 255;
        }
        return new double[]{clamp(r), clamp(g), clamp(b)};
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(255, v));
    }
}
