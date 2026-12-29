package org.camferl;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;

/**
 * Utilidades de almacenamiento para Android 8 y 9 (API 26-28).
 * En API 29+ se usa MediaStore con RELATIVE_PATH; por debajo se escribe
 * directamente en las carpetas publicas y se avisa al MediaScanner.
 */
final class StorageCompat {
    private static final String TAG = "CamFerL";

    private StorageCompat() {}

    static boolean legacy() {
        return Build.VERSION.SDK_INT < 29;
    }

    /** Raiz de la tarjeta SD extraible, o null si no hay. */
    static File sdRoot(Context ctx) {
        try {
            File[] dirs = ctx.getExternalFilesDirs(null);
            if (dirs == null || dirs.length < 2 || dirs[1] == null) return null;
            File f = dirs[1];
            // /storage/XXXX/Android/data/org.camferl/files -> /storage/XXXX
            for (int i = 0; i < 4 && f != null; i++) f = f.getParentFile();
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    /** Volumen de la SD en MediaStore (API 29+) o su ruta (API 26-28), o null. */
    static String sdVolumeName(Context ctx) {
        if (legacy()) {
            File r = sdRoot(ctx);
            return r == null ? null : r.getAbsolutePath();
        }
        try {
            for (String v : MediaStore.getExternalVolumeNames(ctx)) {
                if (!MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(v)) return v;
            }
        } catch (Exception e) {
            Log.w(TAG, "volumenes", e);
        }
        return null;
    }

    static boolean isSdLegacy(Context ctx, File dir) {
        File root = sdRoot(ctx);
        return root != null && dir != null
                && dir.getAbsolutePath().startsWith(root.getAbsolutePath());
    }

    static File videoDirLegacy(Context ctx, boolean wantSd) {
        File root = wantSd ? sdRoot(ctx) : null;
        if (root == null) root = Environment.getExternalStorageDirectory();
        return new File(new File(root, Environment.DIRECTORY_MOVIES), "CamFerL");
    }

    static File downloadDirLegacy(Context ctx, boolean wantSd) {
        File root = wantSd ? sdRoot(ctx) : null;
        if (root == null) root = Environment.getExternalStorageDirectory();
        return new File(new File(root, Environment.DIRECTORY_DOWNLOADS), "CamFerL");
    }

    static File picturesDirLegacy() {
        return new File(new File(Environment.getExternalStorageDirectory(),
                Environment.DIRECTORY_PICTURES), "CamFerL");
    }

    static void scan(Context ctx, File f) {
        try {
            if (f != null && f.exists()) {
                MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()},
                        null, null);
            }
        } catch (Exception e) {
            Log.w(TAG, "escanear " + f, e);
        }
    }
}
