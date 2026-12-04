package com.shield.app.hal;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Point;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.system.Os;
import android.system.OsConstants;
import android.telephony.TelephonyManager;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.util.DisplayMetrics;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;
import android.view.Display;
import android.view.WindowManager;

import com.shield.app.ui.T;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

/** Everything Android tells an ordinary app about the device. It is only shown: never stored or sent. */
public final class DeviceInfo {
    /** Rows of a screen. A row without a value starts a new group. */
    public static final class Rows {
        public final List<String[]> all = new ArrayList<>();

        Rows title(String t) {
            all.add(new String[] {t});
            return this;
        }

        Rows add(String name, Object value) {
            String v = value == null ? "" : value.toString().trim();
            if (!v.isEmpty() && !v.equalsIgnoreCase("unknown") && !v.equals("null")) all.add(new String[] {name, v});
            return this;
        }
    }

    private final Context c;
    private final PackageManager pm;

    public DeviceInfo(Context c) {
        this.c = c;
        pm = c.getPackageManager();
    }

    private static String yes(boolean b) { return b ? T.t("Sim") : T.t("Não"); }

    private static String num(double v, int digits) { return String.format(T.lang().equals("en") ? Locale.US : new Locale("pt", "BR"), "%." + digits + "f", v); }

    private String size(long bytes) { return Formatter.formatShortFileSize(c, bytes); }

    private static String file(String path) {
        try {
            return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8).trim();
        } catch (IOException | SecurityException e) {
            return "";  // Android does not show it to apps on this device
        }
    }

    private static String line(String text, String key) {
        for (String l : text.split("\n")) {
            String[] w = l.split(":", 2);
            if (w.length == 2 && w[0].trim().equalsIgnoreCase(key)) return w[1].trim();
        }
        return "";
    }

    public Rows device() {
        long up = SystemClock.elapsedRealtime() / 60000;
        return new Rows().add(T.t("Modelo"), Build.MODEL).add(T.t("Fabricante"), Build.MANUFACTURER).add(T.t("Marca"), Build.BRAND)
                .add(T.t("Nome do produto"), Build.PRODUCT).add(T.t("Nome interno"), Build.DEVICE).add(T.t("Placa"), Build.BOARD).add("Hardware", Build.HARDWARE)
                .add(T.t("Tipo"), c.getResources().getConfiguration().smallestScreenWidthDp >= 600 ? "Tablet" : T.t("Celular"))
                .add("Bootloader", Build.BOOTLOADER).add(T.t("Versão do modem"), Build.getRadioVersion())
                .add(T.t("Ligado há"), up < 60 ? T.t("%s min", up) : T.t("%s h %s min", up / 60, up % 60));
    }

    public Rows android() {
        KeyguardManager k = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        String bio = "";
        if (pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)) bio = T.t("Digital");
        if (pm.hasSystemFeature("android.hardware.biometrics.face")) bio += (bio.isEmpty() ? "" : ", ") + T.t("Rosto");
        if (pm.hasSystemFeature("android.hardware.biometrics.iris")) bio += (bio.isEmpty() ? "" : ", ") + T.t("Íris");
        return new Rows().title(T.t("Sistema")).add(T.t("Versão"), "Android " + Build.VERSION.RELEASE).add("API", Build.VERSION.SDK_INT)
                .add(T.t("Compilação"), Build.DISPLAY).add(T.t("Data da compilação"), DateFormat.getDateFormat(c).format(new Date(Build.TIME)))
                .add(T.t("Núcleo"), System.getProperty("os.version")).add(T.t("Idioma do Android"), Locale.getDefault().getDisplayName())
                .add(T.t("Fuso horário"), TimeZone.getDefault().getID())
                .title(T.t("Segurança")).add(T.t("Correção de segurança"), Build.VERSION.SECURITY_PATCH)
                .add(T.t("Bloqueio de tela"), yes(k != null && k.isDeviceSecure())).add(T.t("Biometria"), bio.isEmpty() ? T.t("Não") : bio)
                .add(T.t("Chip de segurança dedicado"), yes(pm.hasSystemFeature("android.hardware.strongbox_keystore")))
                .add(T.t("Inicialização verificada"), yes(pm.hasSystemFeature(PackageManager.FEATURE_VERIFIED_BOOT)))
                .add(T.t("Opções do desenvolvedor"), yes(Settings.Global.getInt(c.getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1))
                .add(T.t("Depuração USB"), yes(Settings.Global.getInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1));
    }

    public Rows cpu() {
        String info = file("/proc/cpuinfo"), model = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL : "";
        if (model.toLowerCase(Locale.ROOT).contains("unknown")) model = "";
        Rows r = new Rows().add(T.t("Modelo"), !model.isEmpty() ? model : !line(info, "Hardware").isEmpty() ? line(info, "Hardware") : line(info, "model name"));
        int cores = Runtime.getRuntime().availableProcessors();
        r.add(T.t("Núcleos"), cores).add(T.t("Arquiteturas"), String.join(", ", Build.SUPPORTED_ABIS)).add("64 bits", yes(Process.is64Bit()));
        Map<String, Integer> groups = new TreeMap<>();
        for (int i = 0; i < cores; i++) {
            String dir = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_", hi = file(dir + "max_freq"), lo = file(dir + "min_freq");
            if (!hi.matches("\\d{5,}")) continue;
            String f = (lo.matches("\\d+") ? num(Long.parseLong(lo) / 1e6, 2) + " – " : "") + num(Long.parseLong(hi) / 1e6, 2) + " GHz";
            groups.merge(f, 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> g : groups.entrySet()) r.add(T.t("%s núcleos", g.getValue()), g.getKey());
        String f = line(info, "Features");
        return r.add(T.t("Recursos"), f.isEmpty() ? line(info, "flags") : f);
    }

    public Rows graphics() {
        Rows r = new Rows();
        EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        EGLConfig[] conf = new EGLConfig[1];
        int[] n = new int[1], v = new int[2];
        // a drawing area that is never shown, only to ask the graphics chip
        if (EGL14.eglInitialize(d, v, 0, v, 1) && EGL14.eglChooseConfig(d, new int[] {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE}, 0, conf, 0, 1, n, 0) && n[0] > 0) {
            EGLContext x = EGL14.eglCreateContext(d, conf[0], EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            EGLSurface s = EGL14.eglCreatePbufferSurface(d, conf[0], new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
            if (EGL14.eglMakeCurrent(d, s, s, x)) {
                GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, v, 0);
                r.add(T.t("Modelo"), GLES20.glGetString(GLES20.GL_RENDERER)).add(T.t("Fabricante"), GLES20.glGetString(GLES20.GL_VENDOR))
                        .add("OpenGL ES", GLES20.glGetString(GLES20.GL_VERSION)).add(T.t("Maior textura"), v[0] + " × " + v[0]);
                EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            }
            EGL14.eglDestroySurface(d, s);
            EGL14.eglDestroyContext(d, x);
            EGL14.eglReleaseThread();
        }
        for (FeatureInfo f : pm.getSystemAvailableFeatures())
            if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(f.name)) r.add("Vulkan", (f.version >> 22) + "." + (f.version >> 12 & 0x3ff) + "." + (f.version & 0xfff));
        return r;
    }

    public Rows memory() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
        Rows r = new Rows().title(T.t("Memória")).add(T.t("Total"), size(m.totalMem)).add(T.t("Em uso"), size(m.totalMem - m.availMem)).add(T.t("Livre"), size(m.availMem));
        String swap = line(file("/proc/meminfo"), "SwapTotal").replaceAll("\\D", "");
        if (!swap.isEmpty() && !swap.equals("0")) r.add(T.t("Memória virtual"), size(Long.parseLong(swap) * 1024));
        r.add(T.t("Tamanho da página"), Os.sysconf(OsConstants._SC_PAGESIZE) / 1024 + " KB");
        StatFs s = new StatFs(Environment.getDataDirectory().getPath());
        return r.title(T.t("Armazenamento")).add(T.t("Total"), size(s.getTotalBytes())).add(T.t("Em uso"), size(s.getTotalBytes() - s.getAvailableBytes())).add(T.t("Livre"), size(s.getAvailableBytes()));
    }

    public Rows screen() {
        Display d = ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay();
        DisplayMetrics m = new DisplayMetrics();
        Point p = new Point();
        d.getRealMetrics(m);
        d.getRealSize(p);
        StringBuilder rates = new StringBuilder();
        java.util.TreeSet<Integer> hz = new java.util.TreeSet<>();
        for (Display.Mode o : d.getSupportedModes()) hz.add(Math.round(o.getRefreshRate()));
        for (int h : hz) rates.append(rates.length() > 0 ? ", " : "").append(h).append(" Hz");
        StringBuilder hdr = new StringBuilder();
        if (d.getHdrCapabilities() != null) for (int t : d.getHdrCapabilities().getSupportedHdrTypes()) {
            String n = t == Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION ? "Dolby Vision" : t == Display.HdrCapabilities.HDR_TYPE_HDR10 ? "HDR10" : t == Display.HdrCapabilities.HDR_TYPE_HLG ? "HLG" : t == 4 ? "HDR10+" : "";
            if (!n.isEmpty()) hdr.append(hdr.length() > 0 ? ", " : "").append(n);
        }
        Rows r = new Rows().add(T.t("Resolução"), p.x + " × " + p.y);
        if (m.xdpi > 0 && m.ydpi > 0) r.add(T.t("Tamanho aproximado"), num(Math.hypot(p.x / m.xdpi, p.y / m.ydpi), 1) + "″");
        return r.add(T.t("Densidade"), m.densityDpi + " dpi").add(T.t("Taxa de atualização"), Math.round(d.getRefreshRate()) + " Hz").add(T.t("Taxas possíveis"), rates)
                .add("HDR", hdr.length() > 0 ? hdr : T.t("Não")).add(T.t("Cores ampliadas"), yes(d.isWideColorGamut()))
                .add(T.t("Tamanho da fonte"), Math.round(c.getResources().getConfiguration().fontScale * 100) + "%");
    }

    public Rows battery() {
        Rows r = new Rows();
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return r;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0), plug = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0), health = i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0);
        r.add(T.t("Carga"), level + "%").add(T.t("Estado"), status == BatteryManager.BATTERY_STATUS_CHARGING ? T.t("Carregando") : status == BatteryManager.BATTERY_STATUS_FULL ? T.t("Cheia") : T.t("Usando a bateria"))
                .add(T.t("Energia"), plug == BatteryManager.BATTERY_PLUGGED_AC ? T.t("Tomada") : plug == BatteryManager.BATTERY_PLUGGED_USB ? "USB" : plug == BatteryManager.BATTERY_PLUGGED_WIRELESS ? T.t("Sem fio") : "")
                .add(T.t("Saúde"), health == BatteryManager.BATTERY_HEALTH_GOOD ? T.t("Boa") : health == BatteryManager.BATTERY_HEALTH_OVERHEAT ? T.t("Quente demais")
                        : health == BatteryManager.BATTERY_HEALTH_DEAD ? T.t("Esgotada") : health == BatteryManager.BATTERY_HEALTH_COLD ? T.t("Fria demais") : health == BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE ? T.t("Tensão alta demais") : "")
                .add(T.t("Temperatura"), num(i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0, 1) + " °C")
                .add(T.t("Tensão"), num(i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000.0, 2) + " V").add(T.t("Tecnologia"), i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY));
        BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        int left = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER), now = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        if (left > 100000 && level > 0) r.add(T.t("Capacidade estimada"), left / 10 / level + " mAh");
        if (Math.abs(now) > 1000 && now != Integer.MIN_VALUE) r.add(T.t("Corrente"), now / 1000 + " mA");
        int cycles = i.getIntExtra("android.os.extra.CYCLE_COUNT", 0);
        return r.add(T.t("Ciclos de carga"), cycles > 0 ? cycles : "");
    }

    public Rows network() {
        Rows r = new Rows();
        ConnectivityManager m = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = m.getActiveNetwork();
        NetworkCapabilities k = n == null ? null : m.getNetworkCapabilities(n);
        LinkProperties l = n == null ? null : m.getLinkProperties(n);
        r.title(T.t("Conexão"));
        if (k == null || l == null) r.add(T.t("Tipo"), T.t("Sem conexão"));
        else {
            String kind = k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" : k.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? T.t("Rede móvel") : k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? T.t("Cabo") : T.t("Outra");
            StringBuilder ip = new StringBuilder(), dns = new StringBuilder(), gate = new StringBuilder();
            for (LinkAddress a : l.getLinkAddresses()) ip.append(ip.length() > 0 ? "\n" : "").append(a.getAddress().getHostAddress());
            for (InetAddress a : l.getDnsServers()) dns.append(dns.length() > 0 ? "\n" : "").append(a.getHostAddress());
            for (RouteInfo o : l.getRoutes()) if (o.isDefaultRoute() && o.getGateway() != null && !o.getGateway().isAnyLocalAddress()) gate.append(gate.length() > 0 ? "\n" : "").append(o.getGateway().getHostAddress());
            r.add(T.t("Tipo"), kind).add("VPN", yes(k.hasTransport(NetworkCapabilities.TRANSPORT_VPN))).add(T.t("Acesso à internet"), yes(k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)))
                    .add(T.t("Dados limitados"), yes(m.isActiveNetworkMetered())).add(T.t("Endereços IP deste aparelho"), ip).add(T.t("Roteador"), gate).add("DNS", dns)
                    .add(T.t("DNS privado"), Build.VERSION.SDK_INT >= 28 ? yes(l.isPrivateDnsActive()) : "").add("Interface", l.getInterfaceName())
                    .add(T.t("Velocidade estimada para baixar"), k.getLinkDownstreamBandwidthKbps() > 0 ? k.getLinkDownstreamBandwidthKbps() / 1000 + " Mbps" : "")
                    .add(T.t("Velocidade estimada para enviar"), k.getLinkUpstreamBandwidthKbps() > 0 ? k.getLinkUpstreamBandwidthKbps() / 1000 + " Mbps" : "");
        }
        TelephonyManager t = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        if (t != null && pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY))
            r.title(T.t("Operadora")).add(T.t("Rede"), t.getNetworkOperatorName()).add(T.t("Chip"), t.getSimOperatorName()).add(T.t("País"), t.getNetworkCountryIso().toUpperCase(Locale.ROOT))
                    .add("Roaming", yes(t.isNetworkRoaming())).add(T.t("Modo avião"), yes(Settings.Global.getInt(c.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1));
        return r;
    }

    private static boolean has(int[] a, int v) {
        if (a != null) for (int x : a) if (x == v) return true;
        return false;
    }

    private static Size biggest(Size[] all) {
        Size best = null;
        if (all != null) for (Size s : all) if (best == null || (long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        return best;
    }

    public Rows cameras() {
        Rows r = new Rows();
        CameraManager m = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        try {
            java.util.Set<String> ids = new java.util.LinkedHashSet<>(java.util.Arrays.asList(m.getCameraIdList()));
            if (Build.VERSION.SDK_INT >= 28) for (String id : m.getCameraIdList()) ids.addAll(m.getCameraCharacteristics(id).getPhysicalCameraIds());
            for (String id : ids) {
                try {
                    camera(r, id, m.getCameraCharacteristics(id));
                } catch (CameraAccessException | IllegalArgumentException ignored) {
                    // Android lists it but does not describe it
                }
            }
        } catch (CameraAccessException ignored) {
            // the camera service is not available now
        }
        if (r.all.isEmpty()) r.add(T.t("Câmeras"), T.t("Este aparelho não tem câmera."));
        return r;
    }

    private void camera(Rows r, String id, CameraCharacteristics k) {
        Integer side = k.get(CameraCharacteristics.LENS_FACING), angle = k.get(CameraCharacteristics.SENSOR_ORIENTATION), hw = k.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
        r.title(T.t("Câmera %s", id) + " · " + (side == null || side == CameraMetadata.LENS_FACING_EXTERNAL ? T.t("Externa") : side == CameraMetadata.LENS_FACING_FRONT ? T.t("Frontal") : T.t("Traseira")));
        StreamConfigurationMap s = k.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size photo = s == null ? null : biggest(s.getOutputSizes(ImageFormat.JPEG)), video = s == null ? null : biggest(s.getOutputSizes(MediaRecorder.class));
        if (photo != null) r.add(T.t("Foto"), num(photo.getWidth() * (double) photo.getHeight() / 1e6, 1) + " MP (" + photo.getWidth() + " × " + photo.getHeight() + ")");
        if (video != null) r.add(T.t("Vídeo"), video.getWidth() + " × " + video.getHeight());
        float[] f = k.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES), l = k.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        if (f != null && f.length > 0) r.add(T.t("Abertura"), "f/" + num(f[0], 1));
        if (l != null && l.length > 0) r.add(T.t("Distância focal"), num(l[0], 2) + " mm");
        SizeF z = k.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        if (z != null) r.add(T.t("Tamanho do sensor"), num(z.getWidth(), 1) + " × " + num(z.getHeight(), 1) + " mm");
        Range<Integer> iso = k.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        if (iso != null) r.add("ISO", iso.getLower() + " – " + iso.getUpper());
        Float zoom = k.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        if (zoom != null) r.add(T.t("Zoom máximo"), num(zoom, 0) + "×");
        r.add("Flash", yes(Boolean.TRUE.equals(k.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))))
                .add(T.t("Estabilização óptica"), yes(has(k.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION), CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)))
                .add(T.t("Foto RAW"), yes(has(k.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES), CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)))
                .add(T.t("Posição do sensor"), angle == null ? "" : angle + "°")
                .add(T.t("Controle pelos aplicativos"), hw == null ? "" : hw == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY ? T.t("Básico") : hw == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED ? T.t("Limitado") : T.t("Completo"));
    }

    public Rows sensors() {
        Rows r = new Rows().title(T.t("Recursos"));
        String[][] f = {{"NFC", PackageManager.FEATURE_NFC}, {"Bluetooth", PackageManager.FEATURE_BLUETOOTH}, {"Bluetooth LE", PackageManager.FEATURE_BLUETOOTH_LE}, {"Wi-Fi", PackageManager.FEATURE_WIFI},
                {"Wi-Fi Direct", PackageManager.FEATURE_WIFI_DIRECT}, {"GPS", PackageManager.FEATURE_LOCATION_GPS}, {"USB OTG", PackageManager.FEATURE_USB_HOST}, {T.t("Infravermelho"), PackageManager.FEATURE_CONSUMER_IR},
                {"UWB", "android.hardware.uwb"}, {"eSIM", "android.hardware.telephony.euicc"}, {T.t("Microfone"), PackageManager.FEATURE_MICROPHONE}, {T.t("Áudio de baixa latência"), PackageManager.FEATURE_AUDIO_LOW_LATENCY}};
        for (String[] x : f) r.add(x[0], yes(pm.hasSystemFeature(x[1])));
        List<Sensor> all = ((SensorManager) c.getSystemService(Context.SENSOR_SERVICE)).getSensorList(Sensor.TYPE_ALL);
        r.title(T.t("Sensores: %s", all.size()));
        for (Sensor s : all) r.add(s.getName(), s.getVendor() + " · " + num(s.getPower(), 2) + " mA");
        return r;
    }
}
