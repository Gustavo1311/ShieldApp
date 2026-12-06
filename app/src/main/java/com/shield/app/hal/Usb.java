package com.shield.app.hal;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * USB seen through Android: the devices plugged in (UsbManager) and the removable drives Android mounted
 * (StorageManager). Shield OS never talks to the hardware: drives are reached through the folder access
 * the person grants once (Storage Access Framework).
 */
public final class Usb {
    private Usb() {}

    /** One line per device: vid:pid, kind, maker, name. Kinds: keyboard, mouse, gamepad, storage, audio, camera, hub, printer, network, other. */
    public static List<String[]> devices(Context c) {
        List<String[]> out = new ArrayList<>();
        UsbManager m = c == null ? null : (UsbManager) c.getSystemService(Context.USB_SERVICE);
        if (m == null) return out;
        try {
            for (UsbDevice d : m.getDeviceList().values()) out.add(describe(d));
        } catch (RuntimeException ignored) {
            // some systems refuse the list without a USB host
        }
        return out;
    }

    public static String[] describe(UsbDevice d) {
        String maker = d.getManufacturerName(), name = d.getProductName();
        return new String[] {String.format(Locale.ROOT, "%04x:%04x", d.getVendorId(), d.getProductId()), kind(d),
                clean(maker), clean(name != null ? name : d.getDeviceName())};
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').trim(); }

    /** What a device is, by its class or by the class of its first interface. */
    public static String kind(UsbDevice d) {
        int cls = d.getDeviceClass(), sub = 0, proto = 0;
        if ((cls == UsbConstants.USB_CLASS_PER_INTERFACE || cls == UsbConstants.USB_CLASS_MISC) && d.getInterfaceCount() > 0) {
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                UsbInterface f = d.getInterface(i);
                cls = f.getInterfaceClass();
                sub = f.getInterfaceSubclass();
                proto = f.getInterfaceProtocol();
                if (cls != UsbConstants.USB_CLASS_AUDIO || i == d.getInterfaceCount() - 1) break;
            }
        }
        switch (cls) {
            case UsbConstants.USB_CLASS_HID: return proto == 1 ? "keyboard" : proto == 2 ? "mouse" : "gamepad";
            case UsbConstants.USB_CLASS_MASS_STORAGE: return "storage";
            case UsbConstants.USB_CLASS_AUDIO: return "audio";
            case UsbConstants.USB_CLASS_VIDEO: return "camera";
            case UsbConstants.USB_CLASS_STILL_IMAGE: return "camera";
            case UsbConstants.USB_CLASS_HUB: return "hub";
            case UsbConstants.USB_CLASS_PRINTER: return "printer";
            case UsbConstants.USB_CLASS_COMM:
            case UsbConstants.USB_CLASS_CDC_DATA:
            case UsbConstants.USB_CLASS_WIRELESS_CONTROLLER: return "network";
            case UsbConstants.USB_CLASS_VENDOR_SPEC: return sub == 0x5D ? "gamepad" : "other";  // Xbox controllers
            default: return "other";
        }
    }

    /** The list for the kernel (/sys/bus/usb/devices). */
    public static String list(Context c) {
        StringBuilder b = new StringBuilder();
        for (String[] d : devices(c)) b.append(String.join("\t", d)).append('\n');
        return b.toString();
    }

    /** Removable drives mounted by Android: id, name, total bytes, free bytes (0 when unknown). */
    public static List<String[]> volumes(Context c) {
        List<String[]> out = new ArrayList<>();
        StorageManager sm = c == null ? null : (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
        if (sm == null) return out;
        for (StorageVolume v : sm.getStorageVolumes()) {
            if (!v.isRemovable() || v.isPrimary()) continue;
            String state = v.getState();
            if (!Environment.MEDIA_MOUNTED.equals(state) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) continue;
            long total = 0, free = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                File dir = v.getDirectory();
                if (dir != null) {
                    total = dir.getTotalSpace();
                    free = dir.getUsableSpace();
                }
            }
            String id = v.getUuid() != null ? v.getUuid() : v.getDescription(c);
            out.add(new String[] {id, v.getDescription(c), String.valueOf(total), String.valueOf(free)});
        }
        return out;
    }

    /** The drive with this id, or null. */
    public static StorageVolume volume(Context c, String id) {
        StorageManager sm = (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
        if (sm == null) return null;
        for (StorageVolume v : sm.getStorageVolumes())
            if (id.equals(v.getUuid()) || id.equals(v.getDescription(c))) return v;
        return null;
    }
}
