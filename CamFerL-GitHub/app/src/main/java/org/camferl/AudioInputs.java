package org.camferl;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Entradas de audio (microfonos) que ve Android: el del movil, un micro USB-C,
 * unos auriculares con micro por jack o un Bluetooth. El menu de audio las
 * lista para poder fijar cual se usa al grabar (setPreferredDevice).
 */
public final class AudioInputs {

    public static final class Input {
        public final int id;          // id de AudioDeviceInfo (cambia al reconectar)
        public final String name;     // "Micro USB-C (Samsung...)", "Micro del móvil"...
        public final String kind;     // "USB", "JACK", "BT", "MIC"
        public final boolean external;

        Input(int id, String name, String kind, boolean external) {
            this.id = id;
            this.name = name;
            this.kind = kind;
            this.external = external;
        }
    }

    private AudioInputs() { }

    /** Entradas utiles para grabar (las externas primero; el micro del movil una sola vez). */
    public static List<Input> list(Context ctx) {
        List<Input> out = new ArrayList<>();
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return out;
            boolean builtinAdded = false;
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (d == null) continue;
                String kind = kindOf(d.getType());
                if (kind == null) continue;
                CharSequence p = d.getProductName();
                String prod = p == null ? "" : p.toString().trim();
                if (kind.equals("MIC")) {
                    // el movil suele anunciar varios micros internos: basta uno
                    if (builtinAdded) continue;
                    builtinAdded = true;
                    out.add(new Input(d.getId(), "Micro del móvil", "MIC", false));
                    continue;
                }
                String head;
                switch (d.getType()) {
                    case AudioDeviceInfo.TYPE_USB_DEVICE: head = "Micro USB-C"; break;
                    case AudioDeviceInfo.TYPE_USB_HEADSET: head = "Auriculares USB-C"; break;
                    case AudioDeviceInfo.TYPE_WIRED_HEADSET: head = "Micro jack"; break;
                    case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: head = "Micro Bluetooth"; break;
                    default: head = "Micro Bluetooth LE"; break;
                }
                String name = head + (prod.isEmpty() ? "" : " (" + prod + ")");
                out.add(new Input(d.getId(), name, kind, true));
            }
            out.sort((a, b) -> Boolean.compare(b.external, a.external));
        } catch (Exception ignored) { }
        return out;
    }

    /** "USB", "JACK", "BT", "MIC" o null si no es una entrada de micro. */
    private static String kindOf(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: return "MIC";
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "USB";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "JACK";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLE_HEADSET: return "BT";
            default: return null;
        }
    }

    /** Dispositivo por su id, o null si ya no esta conectado. */
    public static AudioDeviceInfo findById(Context ctx, int id) {
        if (id < 0) return null;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (d != null && d.getId() == id) return d;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Nombre legible de la entrada con ese id ("" si ya no existe). */
    public static String name(Context ctx, int id) {
        if (id < 0) return "";
        AudioDeviceInfo d = findById(ctx, id);
        if (d == null) return "";
        for (Input in : list(ctx)) {
            if (in.id == id) return in.name;
        }
        return MicTest.deviceName(d);
    }

    /** true si hay algun micro externo conectado ahora mismo (USB-C, jack, Bluetooth). */
    public static boolean hasExternal(Context ctx) {
        for (Input in : list(ctx)) {
            if (in.external) return true;
        }
        return false;
    }
}
