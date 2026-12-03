package com.shield.app.ui;

import dalvik.system.InMemoryDexClassLoader;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Abre aplicativos com janela instalados por pacotes .spi.
 * O nucleo so entrega o codigo se a assinatura conferir com a chave gravada no APK.
 * A checagem e refeita a cada abertura e o codigo vai direto para a memoria.
 */
final class AppLoader {
    /** Versao da interface oferecida aos aplicativos. Suba ao remover ou mudar algo que eles usam. */
    static final int API = 2;
    static String key = "";

    private AppLoader() {}

    static Map<String, String> parse(String desktop) {
        Map<String, String> m = new HashMap<>();
        for (String l : desktop.split("\n")) {
            int eq = l.indexOf('=');
            if (eq > 0) m.put(l.substring(0, eq).trim(), l.substring(eq + 1).trim());
        }
        return m;
    }

    static int number(String s, int radix, int def) {
        try {
            return Integer.parseInt(s, radix);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static void load(Shell shell, String id, Consumer<ShellApp> cb) {
        Session.call(r -> {
            if (!r.ok()) {
                refuse(shell, r.status == Session.EPERM ? T.t("O código não tem a assinatura esperada. Remova o aplicativo em Programas e instale de novo.") : r.error());
                return;
            }
            int cut = 0;
            while (cut < r.data.length && r.data[cut] != 0) cut++;
            Map<String, String> d = parse(new String(r.data, 0, cut, StandardCharsets.UTF_8));
            if (number(d.get("api"), 10, 0) != API) {
                refuse(shell, T.t("Esta versão não combina com o sistema. Conecte à internet e abra o Shield App de novo para atualizar."));
                return;
            }
            try {
                ByteBuffer dex = ByteBuffer.wrap(Arrays.copyOfRange(r.data, cut + 1, r.data.length));
                Class<?> c = new InMemoryDexClassLoader(dex, Shell.class.getClassLoader()).loadClass(d.get("class"));
                cb.accept((ShellApp) c.getConstructor(Shell.class).newInstance(shell));
            } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
                refuse(shell, T.t("O aplicativo não pôde ser iniciado: %s", e));
            }
        }, "app", id, key);
    }

    private static void refuse(Shell shell, String why) {
        shell.dialog(T.t("Aplicativo recusado"), why, null).button(T.t("Fechar"), Ui.FLAT, null);
    }
}
