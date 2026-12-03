package com.shield.app.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Lista de aplicativos que a pessoa arruma: a barra ou a tela inicial. Fica salva na pasta dela. */
final class Shelf {
    /** Espaco aberto enquanto um icone e arrastado; nunca e salvo. */
    private static final String GAP = "";

    private final Shell shell;
    private final String file;
    private final Runnable changed;
    final int max;
    private List<String> ids;

    Shelf(Shell s, String file, int max, Runnable changed, String... initial) {
        shell = s;
        this.file = file;
        this.max = max;
        this.changed = changed;
        ids = new ArrayList<>(Arrays.asList(initial));
    }

    private String dir() { return shell.home() + "/.config"; }

    void load() {
        Session.call(r -> {
            if (r.ok()) {
                ids.clear();
                for (String l : r.text().split("\n")) if (!l.trim().isEmpty()) ids.add(l.trim());
            }
            changed.run();
        }, "read", dir() + "/" + file);
    }

    void save() {
        ids.remove(GAP);
        Session.call(null, "run", "", "mkdir", "-p", dir());
        Session.call(null, "write", dir() + "/" + file, String.join("\n", ids) + "\n");
        changed.run();
    }

    /** O que aparece, em ordem; null e o espaco aberto. Desinstalados continuam na lista e voltam ao lugar. */
    List<Shell.Entry> shown() {
        List<Shell.Entry> out = new ArrayList<>();
        for (String id : ids) {
            Shell.Entry e = visible(id);
            if (e != null || id.equals(GAP)) out.add(e);
        }
        return out;
    }

    private Shell.Entry visible(String id) {
        Shell.Entry e = shell.entry(id);
        return e == null || e.hidden ? null : e;
    }

    boolean has(String id) { return ids.contains(id); }

    boolean full() { return shown().size() - (has(GAP) ? 1 : 0) >= max; }

    void add(String id) {
        if (full()) {
            shell.toast(T.t("A barra já tem %s aplicativos. Remova um antes.", max));
            return;
        }
        ids.add(id);
        save();
    }

    void remove(String id) {
        ids.remove(id);
        save();
    }

    // ---------- durante o arrasto ----------

    List<String> copy() { return new ArrayList<>(ids); }

    void restore(List<String> l) { ids = l; }

    void take(String id) { ids.remove(id); }

    /** Abre o espaco na posicao visivel n (negativo fecha). Retorna se algo mudou. */
    boolean gap(int n) {
        List<String> before = copy();
        ids.remove(GAP);
        if (n >= 0) {
            int at = 0;
            for (int seen = 0; at < ids.size() && seen < n; at++) if (visible(ids.get(at)) != null) seen++;
            ids.add(at, GAP);
        }
        return !before.equals(ids);
    }

    /** Coloca o aplicativo no espaco aberto. */
    boolean fill(String id) {
        int at = ids.indexOf(GAP);
        if (at < 0) return false;
        ids.set(at, id);
        for (int i = ids.size() - 1; i >= 0; i--) if (i != at && ids.get(i).equals(id)) ids.remove(i);
        return true;
    }
}
