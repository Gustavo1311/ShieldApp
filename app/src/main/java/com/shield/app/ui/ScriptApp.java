package com.shield.app.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.Base64;
import android.view.MotionEvent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shield.app.R;
import com.shield.app.ShieldNative;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Window of a program made with Shield Tools.
 * The program runs inside Shield OS and only says what to show; this class draws it and sends back
 * taps and typing. It never runs code from the program.
 */
final class ScriptApp extends ShellApp {
    private final String program, name;
    private final boolean anon;  // an anonymous tab of Véu
    private long win;
    private boolean opened, closed, failed, dark;
    private Page page, tabsPage;
    private Item root, head, foot;  // the content that scrolls, and the bars fixed above and below it
    private boolean tabsAnon;       // the kind of tabs the tab manager shows
    private String[] shown;  // last content, to draw again when the theme changes
    private int sent;
    private final Map<Integer, Bitmap> pictures = new HashMap<>();  // pictures of web pages (Véu), sent once

    /** What the program asked to show, and the view that shows it. */
    private static final class Item {
        String type, id = "-1", text = "", extra = "";
        final List<Item> kids = new ArrayList<>();
        View view;
        LinearLayout box;
        int typed;

        Item(String type) { this.type = type; }
    }

    ScriptApp(Shell s, String program, String name) { this(s, program, name, false); }

    ScriptApp(Shell s, String program, String name, boolean anon) {
        super(s);
        this.program = program;
        this.name = name;
        this.anon = anon;
    }

    /** A window of the program, of that kind (normal or anonymous): the tab manager lists them. */
    boolean isTab(String program, boolean anon) { return this.program.equals(program) && this.anon == anon; }

    /** What the window shows in its title, for the tab manager. */
    String tabTitle() { return shown != null && shown.length > 2 && !shown[2].isEmpty() ? shown[2] : name; }

    @Override
    protected boolean splits() { return false; }

    @Override
    public void start() {
        page = page(name);
        root = new Item("root");
        root.box = Ui.column(c);
        head = new Item("head");
        head.box = Ui.column(c);
        head.box.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        foot = new Item("foot");
        foot.box = new LinearLayout(c);
        foot.box.setGravity(Gravity.CENTER_VERTICAL);
        ScrollView s = Ui.page(c, root.box);
        LinearLayout all = Ui.column(c);
        all.addView(head.box, new LinearLayout.LayoutParams(-1, -2));
        all.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));
        all.addView(foot.box, new LinearLayout.LayoutParams(-1, -2));
        push(page.body(all));
        if (shown != null) draw(shown, false);
        if (opened) return;
        opened = true;
        Session.call(r -> {
            if (!r.ok()) {
                page.body(Ui.status(c, R.drawable.ic_package, T.t("O aplicativo não abriu"),
                        r.status == Session.EPERM || r.status == Session.EACCES ? T.t("O arquivo dele foi alterado ou não pode ser executado.") : r.error()));
                return;
            }
            win = Long.parseLong(r.text());
            if (closed) Session.call(null, "win_close", win);
            else new Thread(this::listen, "window").start();
        }, anon ? new Object[] {"win_open", program, "anon"} : new Object[] {"win_open", program});
    }

    private void listen() {
        int seen = 0;
        byte[] f;
        while (!closed && (f = ShieldNative.windowFrame(win, seen, 1000)) != null) {
            if (f.length == 0) continue;
            String[] v = new String(f, StandardCharsets.UTF_8).split("\0", -1);
            seen = Integer.parseInt(v[0]);
            page.root.post(() -> {
                if (!closed) draw(v, true);
            });
        }
        page.root.post(() -> {
            if (!closed && !failed) shell.close(this);
        });
    }

    private void send(String kind, String id, String value) {
        if (win != 0) ShieldNative.windowEvent(win, (++sent + "\0" + kind + "\0" + id + "\0" + value).getBytes(StandardCharsets.UTF_8));
    }

    // ---------------- drawing ----------------

    /** frame, last event seen by the program, title, open screens, notice; then type, id, text and extra of each element. */
    private void draw(String[] f, boolean fresh) {
        shown = f;
        page.title(f[2], null);
        page.back.setVisibility(f[3].equals("1") ? View.GONE : View.VISIBLE);
        if (fresh && !f[4].isEmpty()) shell.toast(f[4]);
        Item now = new Item("root");
        List<Item> open = new ArrayList<>();
        open.add(now);
        StringBuilder got = new StringBuilder();
        for (int i = 5; i + 3 < f.length; i += 4) {
            if (f[i].equals("pageimg")) {  // id, "WxH", RGBA in base64
                if (fresh && picture(f[i + 1], f[i + 2], f[i + 3])) got.append(got.length() > 0 ? "," : "").append(f[i + 1]);
                continue;
            }
        }
        if (got.length() > 0) send("got", f[0] + ":1", got.toString());
        dark = false;
        for (int i = 5; i + 3 < f.length; i += 4) {
            if (f[i].equals("pageimg")) continue;
            if (f[i].equals("mode")) {  // the look of the bars: "dark" in anonymous tabs
                dark = f[i + 2].equals("dark");
                continue;
            }
            if (f[i].equals("action")) {  // something only the system can do, asked once
                if (fresh) act(f[i + 2]);
                continue;
            }
            Item parent = open.get(open.size() - 1);
            if (f[i].equals("end")) {
                if (open.size() > 1) open.remove(open.size() - 1);
                continue;
            }
            Item x = new Item(f[i]);
            x.id = f[0] + ":" + f[i + 1];
            x.text = f[i + 2];
            x.extra = f[i + 3];
            parent.kids.add(x);
            if (x.type.equals("row") || x.type.equals("head") || x.type.equals("foot")) open.add(x);
            if (x.type.equals("error")) failed = true;
        }
        // the bars stay fixed above and below what scrolls
        Item top = new Item("head"), bottom = new Item("foot");
        for (int i = now.kids.size() - 1; i >= 0; i--) {
            Item x = now.kids.get(i);
            if (x.type.equals("head")) top = now.kids.remove(i);
            else if (x.type.equals("foot")) bottom = now.kids.remove(i);
        }
        int ack = Integer.parseInt(f[1]);
        update(root, now, ack);
        update(head, top, ack);
        update(foot, bottom, ack);
        paintBars();
        if (got.length() > 0)
            for (Item x : root.kids)
                if (x.type.equals("page"))
                    for (String id : got.toString().split(",")) ((PageView) x.view).arrived(Integer.parseInt(id));
    }

    private boolean picture(String id, String size, String data) {
        try {
            int key = Integer.parseInt(id);
            if (pictures.containsKey(key)) return true;
            String[] wh = size.split("x");
            int w = Integer.parseInt(wh[0]), h = Integer.parseInt(wh[1]);
            if (w <= 0 || h <= 0 || w > 4096 || h > 4096) return false;
            byte[] px = Base64.decode(data, Base64.DEFAULT);
            if (px.length != w * h * 4) return false;
            int[] argb = new int[w * h];
            for (int i = 0, j = 0; i < argb.length; i++, j += 4)
                argb[i] = (px[j + 3] & 0xff) << 24 | (px[j] & 0xff) << 16 | (px[j + 1] & 0xff) << 8 | (px[j + 2] & 0xff);
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.setPixels(argb, 0, w, 0, 0, w, h);
            pictures.put(key, b);
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            return false;
        }
    }

    private static boolean same(Item a, Item b) {
        // the label of a switch is part of its row, and an item is only tappable when it has an action
        return a.type.equals(b.type) && (!a.type.equals("switch") || a.text.equals(b.text)) && (!a.type.equals("item") || a.id.endsWith(":-1") == b.id.endsWith(":-1"));
    }

    /** Reuses the views already on screen: the field being typed in is never replaced. */
    private void update(Item old, Item now, int ack) {
        int at = 0;
        for (Item x : now.kids) {
            int found = -1;
            for (int i = at; i < old.kids.size(); i++) {
                if (same(old.kids.get(i), x)) found = i;
                if (found >= 0 || old.kids.get(i).view.hasFocus()) break;
            }
            for (; found > at; found--) remove(old, at);
            if (found < 0) {
                x.view = make(x);
                old.kids.add(at, x);
                old.box.addView(x.view, at, params(old, x));
                if (x.type.equals("row")) {
                    Item copy = new Item("row");
                    copy.kids.addAll(x.kids);
                    x.kids.clear();
                    update(x, copy, ack);
                }
            } else {
                Item o = old.kids.get(at);
                o.id = x.id;
                o.text = x.text;
                if (o.type.equals("row")) update(o, x, ack);
                else if (o.typed <= ack) {  // otherwise the program is still answering older letters
                    o.extra = x.extra;
                    fill(o);
                }
            }
            at++;
        }
        while (old.kids.size() > at) remove(old, at);
    }

    private static void remove(Item old, int i) {
        old.kids.remove(i);
        old.box.removeViewAt(i);
    }

    private static LinearLayout.LayoutParams params(Item parent, Item x) {
        if (parent.type.equals("foot")) return new LinearLayout.LayoutParams(0, Ui.dp(54), 1);
        if (parent.type.equals("head")) return Ui.wide(x.type.equals("text") ? 2 : 8);
        if (!parent.type.equals("row")) return Ui.wide(x.type.equals("title") || x.type.equals("text") ? 8 : 10);
        if (x.type.equals("icon")) return new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48));  // an icon next to a field keeps its size
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    /** The bars of anonymous tabs are dark, in any theme. */
    private void paintBars() {
        int bg = dark ? 0xFF2A2A30 : Theme.window(), fg = dark ? 0xFFFFFFFF : Theme.fg();
        head.box.setBackgroundColor(bg);
        foot.box.setBackgroundColor(bg);
        head.box.setPadding(Ui.dp(14), Ui.dp(6), Ui.dp(14), Ui.dp(4));
        for (Item bar : new Item[] {head, foot}) tint(bar, fg);
    }

    private void tint(Item parent, int fg) {
        for (Item x : parent.kids) {
            if (x.type.equals("row")) tint(x, fg);
            else if (x.type.equals("icon")) ((ImageView) x.view).setImageTintList(android.content.res.ColorStateList.valueOf(fg));
            else if (x.type.equals("tabs")) ((TabsButton) x.view).color(fg);
            else if (x.type.equals("text")) ((TextView) x.view).setTextColor(dark ? 0xFFC8C8D0 : Theme.dim());
        }
    }

    /** Requests of the program that only the system can do. */
    private void act(String what) {
        if (what.equals("close-other-tabs"))  // new identity: the other tabs go away with their cookies
            for (Shell.Window w : allTabs()) if (w.app != this) shell.close(w.app);
    }

    private void fill(Item x) {
        switch (x.type) {
            case "input": case "password": {
                EditText e = (EditText) x.view;
                e.setHint(x.text);
                e.setContentDescription(x.text);
                if (!e.getText().toString().equals(x.extra)) {
                    e.setText(x.extra);
                    e.setSelection(e.length());
                }
                return;
            }
            case "switch": {
                Ui.Toggle t = (Ui.Toggle) x.view.getTag();
                if (t.on != x.extra.equals("1")) t.setOn(!t.on);
                return;
            }
            case "progress":
                try {
                    ((Ui.Level) x.view).set(Math.max(0, Float.parseFloat(x.text) / 100));
                } catch (NumberFormatException e) {
                    ((Ui.Level) x.view).set(1);
                }
                return;
            case "space": case "row": return;
            case "icon": {
                ImageView i = (ImageView) x.view;
                String[] k = x.extra.split(":");
                int res = c.getResources().getIdentifier("ic_" + k[0], "drawable", c.getPackageName());
                i.setImageResource(res != 0 ? res : R.drawable.ic_package);
                boolean off = k.length > 1 && k[1].equals("off");
                i.setAlpha(off ? 0.3f : 1f);
                i.setContentDescription(x.text);
                return;
            }
            case "tabs":
                ((TabsButton) x.view).count(shell.tabsOf(program, anon).size());
                x.view.setContentDescription(x.text);
                return;
            case "canvas": ((Picture) x.view).set(x.text, x.extra); return;
            case "page": ((PageView) x.view).set(x.text, x.extra); return;
            default:
                if (!((TextView) x.view).getText().toString().equals(x.text)) ((TextView) x.view).setText(x.text);  // a frame a second must not lay out the page again
        }
    }

    private View make(Item x) {
        switch (x.type) {
            case "row":
                x.box = new LinearLayout(c);
                x.box.setGravity(Gravity.CENTER_VERTICAL);
                GradientDrawable gap = new GradientDrawable();
                gap.setSize(Ui.dp(10), 0);
                x.box.setDividerDrawable(gap);
                x.box.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
                return x.box;
            case "space": {
                View v = new View(c);
                v.setMinimumHeight(Ui.dp(20));
                return v;
            }
            case "progress": x.view = new Ui.Level(c, 0); break;
            case "canvas": x.view = new Picture(c, (kind, value) -> send(kind, x.id, value)); break;
            case "page": x.view = new PageView(c, pictures, (kind, value) -> send(kind, x.id, value)); break;
            case "button":
                x.view = Ui.button(c, "", Ui.FLAT, v -> {
                    shell.hideKeyboard();  // a button ends the typing (Save, Send)
                    send("tap", x.id, "");
                });
                break;
            case "icon":
                x.view = Ui.iconButton(c, R.drawable.ic_package, x.text, dark ? 0xFFFFFFFF : Theme.fg(), v -> {
                    if (x.extra.endsWith(":off")) return;
                    shell.hideKeyboard();
                    send("tap", x.id, "");
                });
                break;
            case "tabs":
                x.view = new TabsButton(c, dark ? 0xFFFFFFFF : Theme.fg());
                x.view.setOnClickListener(v -> showTabs());
                break;
            case "input": case "password": {
                EditText e = Ui.entry(c, x.text, x.type.equals("password"));
                e.setText(x.extra);
                e.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
                e.setOnEditorActionListener((v, action, ev) -> {  // Enter or the Go key of the keyboard
                    shell.hideKeyboard();
                    send("submit", x.id, x.extra);
                    return true;
                });
                e.addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int a, int b, int n) {}

                    @Override
                    public void onTextChanged(CharSequence s, int a, int b, int n) {}

                    @Override
                    public void afterTextChanged(Editable s) {
                        if (s.toString().equals(x.extra)) return;  // came from the program
                        x.extra = s.toString();
                        send("value", x.id, x.extra);
                        x.typed = sent;
                    }
                });
                x.view = e;
                return e;
            }
            case "switch": {
                Ui.Toggle t = new Ui.Toggle(c, x.extra.equals("1"));
                t.setContentDescription(x.text);
                View.OnClickListener l = v -> {
                    t.setOn(!t.on);
                    send("value", x.id, t.on ? "1" : "");
                    x.typed = sent;
                };
                t.setOnClickListener(l);
                LinearLayout r = Ui.row(c, 0, x.text, null, t, l);
                r.setBackground(Ui.press(Ui.round(Theme.card(), 12), 12, Theme.fg()));
                r.setTag(t);
                return r;
            }
            case "item": {
                TextView t = Ui.text(c, "", 16, Theme.fg());
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setMinHeight(Ui.dp(52));
                t.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));
                t.setBackground(Ui.press(Ui.round(Theme.card(), 12), 12, Theme.fg()));
                if (!x.id.endsWith(":-1")) t.setOnClickListener(v -> {
                    shell.hideKeyboard();
                    send("tap", x.id, "");
                });
                x.view = t;
                break;
            }
            case "title": x.view = Ui.bold(Ui.text(c, "", 26, Theme.fg())); break;
            case "error": x.view = Ui.text(c, "", 16, Theme.danger()); break;
            default: x.view = Ui.text(c, "", 16, Theme.fg());
        }
        fill(x);
        return x.view;
    }

    /** A picture the program draws (RGB565, little-endian, in base64); drags and taps go back to it. */
    static final class Picture extends View {
        interface Out { void send(String kind, String value); }

        private final Out out;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect dst = new Rect();
        private Bitmap bmp;
        private ByteBuffer buf;
        private float lastX, lastY, startX, startY, accX, accY;
        private long downAt, sentAt;
        private boolean moved;

        Picture(Context c, Out out) {
            super(c);
            this.out = out;
            setContentDescription(T.t("Imagem do programa"));
        }

        void set(String size, String data) {
            String[] wh = size.split("x");
            int w, h;
            try {
                w = Integer.parseInt(wh[0]);
                h = Integer.parseInt(wh[1]);
            } catch (RuntimeException e) {
                return;
            }
            if (w <= 0 || h <= 0 || w > 2048 || h > 2048) return;
            byte[] px;
            try {
                px = Base64.decode(data, Base64.DEFAULT);
            } catch (IllegalArgumentException e) {
                return;
            }
            if (px.length != w * h * 2) return;
            if (bmp == null || bmp.getWidth() != w || bmp.getHeight() != h) {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                requestLayout();
            }
            if (buf == null || buf.capacity() != px.length) buf = ByteBuffer.allocate(px.length);
            buf.clear();
            buf.put(px);
            buf.rewind();
            bmp.copyPixelsFromBuffer(buf);
            invalidate();
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            int h = bmp == null ? w * 3 / 4 : w * bmp.getHeight() / bmp.getWidth();
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (bmp == null) return;
            dst.set(0, 0, getWidth(), getHeight());
            cv.drawBitmap(bmp, null, dst, paint);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (bmp == null || getWidth() == 0) return false;
            float scale = (float) bmp.getWidth() / getWidth();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);  // the page does not scroll while turning
                    lastX = startX = e.getX();
                    lastY = startY = e.getY();
                    accX = accY = 0;
                    moved = false;
                    downAt = e.getEventTime();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    accX += (e.getX() - lastX) * scale;
                    accY += (e.getY() - lastY) * scale;
                    lastX = e.getX();
                    lastY = e.getY();
                    if (Math.abs(e.getX() - startX) + Math.abs(e.getY() - startY) > Ui.dp(8)) moved = true;
                    if (moved && e.getEventTime() - sentAt >= 30 && (Math.abs(accX) >= 1 || Math.abs(accY) >= 1)) {
                        out.send("drag", Math.round(accX) + " " + Math.round(accY));
                        accX = accY = 0;
                        sentAt = e.getEventTime();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved && e.getEventTime() - downAt < 500) {
                        performClick();
                        out.send("tap", Math.round(e.getX() * scale) + " " + Math.round(e.getY() * scale));
                    } else if (Math.abs(accX) >= 1 || Math.abs(accY) >= 1) out.send("drag", Math.round(accX) + " " + Math.round(accY));
                    return true;
                default:
                    return true;
            }
        }

        @Override
        public boolean performClick() { return super.performClick(); }
    }

    // ---------------- window ----------------

    @Override
    public boolean back() {
        if (tabsPage != null) {
            closeTabs();
            return true;
        }
        if (shown == null || failed || shown[3].equals("1")) return false;
        shell.hideKeyboard();
        send("back", "", "");
        return true;
    }

    @Override
    public void resumed() {
        send("resume", "", "");
        refreshTabs();
    }

    // ---------------- tabs (Véu): each tab is a window of its own, with its own process ----------------

    private static final int MAX_TABS = 8;

    private List<Shell.Window> allTabs() {
        List<Shell.Window> all = new ArrayList<>(shell.tabsOf(program, false));
        all.addAll(shell.tabsOf(program, true));
        return all;
    }

    private Shell.Window myWindow() {
        for (Shell.Window w : shell.windows) if (w.app == this) return w;
        return null;
    }

    private void refreshTabs() {
        if (foot == null) return;
        for (Item x : foot.kids)
            if (x.type.equals("tabs")) ((TabsButton) x.view).count(shell.tabsOf(program, anon).size());
    }

    private void newTab(boolean anonymous) {
        if (shell.tabsOf(program, anonymous).size() >= MAX_TABS) {
            shell.toast(T.t("Já há 8 abas abertas. Feche uma para abrir outra."));
            return;
        }
        closeTabs();
        shell.openTab(program, anonymous);
        refreshAllTabs();
    }

    private void closeTabs() {
        if (tabsPage == null) return;
        tabsPage = null;
        pop();
        refreshAllTabs();
    }

    /** Closes tabs; when this one goes too, another tab takes its place on the screen. */
    private void closeTabWindows(List<Shell.Window> gone) {
        boolean self = false;
        for (Shell.Window w : gone) {
            if (w.app == this) self = true;
            else shell.close(w.app);
        }
        if (self) {
            // this tab goes too: the tab manager stays open in another tab, on the same kind of tabs
            List<Shell.Window> rest = allTabs();
            rest.remove(myWindow());
            List<Shell.Window> same = shell.tabsOf(program, tabsAnon);
            same.remove(myWindow());
            Shell.Window next = !same.isEmpty() ? same.get(same.size() - 1) : rest.isEmpty() ? null : rest.get(rest.size() - 1);
            boolean kind = tabsAnon, managing = tabsPage != null;
            tabsPage = null;
            shell.close(this);
            if (next != null) {
                shell.focus(next);
                ScriptApp other = (ScriptApp) next.app;
                if (managing) other.showTabs(kind);
            }
        } else if (tabsPage != null) fillTabs();
        refreshAllTabs();
    }

    /** The number on the tab button of every tab. */
    private void refreshAllTabs() {
        for (Shell.Window w : allTabs()) ((ScriptApp) w.app).refreshTabs();
    }

    private void showTabs(boolean kind) {
        showTabs();
        tabsAnon = kind;
        fillTabs();
    }

    private LinearLayout modes, grid;

    /** The tab manager: the two kinds of tabs, a grid of previews and the floating + button. */
    private void showTabs() {
        if (tabsPage != null) return;
        shell.hideKeyboard();
        Shell.Window me = myWindow();
        if (me != null) shell.snapshot(me);
        tabsAnon = anon;
        Page p = page(T.t("Abas"));
        p.onBack = () -> {
            closeTabs();
            return true;
        };
        p.action(R.drawable.ic_more, T.t("Mais opções"), v -> shell.menu(T.t("Abas"), new String[] {T.t("Fechar todas as abas")}, new int[] {R.drawable.ic_close},
                new Runnable[] {() -> {
                    List<Shell.Window> tabs = shell.tabsOf(program, tabsAnon);
                    if (tabs.isEmpty()) return;
                    shell.dialog(tabsAnon ? T.t("Fechar todas as abas anônimas?") : T.t("Fechar todas as abas?"), null, null)
                            .button(T.t("Fechar todas"), Ui.DESTRUCTIVE, () -> closeTabWindows(shell.tabsOf(program, tabsAnon)))
                            .button(T.t("Cancelar"), Ui.FLAT, null);
                }}));
        FrameLayout body = new FrameLayout(c);
        LinearLayout col = Ui.column(c);
        modes = new LinearLayout(c);
        modes.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(6));
        col.addView(modes, new LinearLayout.LayoutParams(-1, -2));
        grid = Ui.column(c);
        grid.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(10), Ui.dp(96));  // room for the floating button
        ScrollView sc = new ScrollView(c);
        sc.addView(grid, new ScrollView.LayoutParams(-1, -2));
        col.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1));
        body.addView(col, new FrameLayout.LayoutParams(-1, -1));
        ImageView fab = new ImageView(c);
        fab.setImageResource(R.drawable.ic_plus);
        fab.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        fab.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), Ui.dp(16));
        fab.setBackground(Ui.press(Ui.round(Theme.accent, 28), 28, 0xFFFFFFFF));
        fab.setElevation(Ui.dp(8));
        fab.setContentDescription(T.t("Nova aba"));
        fab.setOnClickListener(v -> newTab(tabsAnon));
        body.addView(fab, new FrameLayout.LayoutParams(Ui.dp(56), Ui.dp(56), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL) {{ bottomMargin = Ui.dp(22); }});
        p.body(body);
        tabsPage = p;
        push(p);
        fillTabs();
    }

    private void fillTabs() {
        modes.removeAllViews();
        for (int k = 0; k < 2; k++) {
            boolean a = k == 1;
            boolean on = a == tabsAnon;
            int n = shell.tabsOf(program, a).size();
            TextView t = Ui.bold(Ui.text(c, (a ? T.t("Abas anônimas") : T.t("Abas")) + "  " + n, 14, on ? 0xFFFFFFFF : Theme.fg()));
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(Ui.dp(40));
            t.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
            t.setBackground(Ui.press(Ui.round(on ? (a ? 0xFF2A2A30 : Theme.accent) : Theme.button(), 20), 20, Theme.fg()));
            t.setContentDescription(a ? T.t("Abas anônimas") : T.t("Abas"));
            t.setOnClickListener(v -> {
                tabsAnon = a;
                fillTabs();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (k == 0) lp.rightMargin = Ui.dp(8);
            modes.addView(t, lp);
        }
        grid.removeAllViews();
        List<Shell.Window> tabs = shell.tabsOf(program, tabsAnon);
        if (tabs.isEmpty()) {
            TextView e = Ui.text(c, tabsAnon ? T.t("Nenhuma aba anônima. Abas anônimas usam sempre o Tor e não gravam histórico.") : T.t("Nenhuma aba."), 15, Theme.dim());
            e.setGravity(Gravity.CENTER);
            e.setPadding(Ui.dp(20), Ui.dp(60), Ui.dp(20), 0);
            grid.addView(e, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        Shell.Window me = myWindow();
        LinearLayout row = null;
        for (int i = 0; i < tabs.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(c);
                grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            row.addView(card(tabs.get(i), tabs.get(i) == me), new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (tabs.size() % 2 == 1) row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
    }

    /** A tab: a square preview of its page, its name below and an X at the top to close it. */
    private View card(Shell.Window w, boolean current) {
        ScriptApp app = (ScriptApp) w.app;
        LinearLayout box = Ui.column(c);
        box.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(10));
        FrameLayout square = new FrameLayout(c) {
            @Override
            protected void onMeasure(int ws, int hs) { super.onMeasure(ws, ws); }  // as tall as it is wide
        };
        GradientDrawable frame = Ui.round(0xFFFFFFFF, 14);
        frame.setStroke(Ui.dp(current ? 3 : 1), current ? Theme.accent : Theme.line());
        square.setBackground(frame);
        square.setPadding(Ui.dp(current ? 3 : 1), Ui.dp(current ? 3 : 1), Ui.dp(current ? 3 : 1), Ui.dp(current ? 3 : 1));
        ImageView preview = new ImageView(c);
        Bitmap top = topSquare(w.thumb);
        if (top != null) {
            preview.setImageBitmap(top);
            preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            preview.setImageResource(w.entry.icon);
            preview.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            preview.setPadding(Ui.dp(36), Ui.dp(36), Ui.dp(36), Ui.dp(36));
        }
        Ui.clip(preview, 12);
        square.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        ImageView x = Ui.iconButton(c, R.drawable.ic_close, T.t("Fechar aba") + ": " + app.tabTitle(), 0xFFFFFFFF, v -> closeTabWindows(java.util.Collections.singletonList(w)));
        x.setBackground(Ui.press(Ui.round(0xA0202124, 18), 18, 0xFFFFFFFF));
        x.setPadding(Ui.dp(9), Ui.dp(9), Ui.dp(9), Ui.dp(9));
        square.addView(x, new FrameLayout.LayoutParams(Ui.dp(36), Ui.dp(36), Gravity.TOP | Gravity.END) {{ topMargin = Ui.dp(6); rightMargin = Ui.dp(6); }});
        square.setContentDescription(T.t("Aba") + ": " + app.tabTitle());
        square.setOnClickListener(v -> {
            closeTabs();
            if (w.app != this) shell.focus(w);
        });
        box.addView(square, new LinearLayout.LayoutParams(-1, -2));
        TextView name = Ui.text(c, app.tabTitle(), 13, Theme.fg());
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER);
        name.setPadding(Ui.dp(4), Ui.dp(6), Ui.dp(4), 0);
        box.addView(name, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    /** The top of the window, square: the preview shows the start of the page. */
    private static Bitmap topSquare(Bitmap b) {
        if (b == null || b.getWidth() == 0 || b.getHeight() == 0) return null;
        int side = Math.min(b.getWidth(), b.getHeight());
        return Bitmap.createBitmap(b, 0, 0, side, side);
    }

    /** The button of the tab manager: a rounded square with the number of tabs. */
    static final class TabsButton extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), digits = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int n = 1;

        TabsButton(Context c, int color) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Ui.dp(2));
            digits.setTextAlign(Paint.Align.CENTER);
            digits.setTextSize(Ui.dp(12));
            digits.setFakeBoldText(true);
            color(color);
            setBackground(Ui.press(null, 24, color));
            setClickable(true);
        }

        void color(int c) {
            line.setColor(c);
            digits.setColor(c);
            invalidate();
        }

        void count(int k) {
            if (k == n) return;
            n = k;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float s = Ui.dp(20), x = (getWidth() - s) / 2f, y = (getHeight() - s) / 2f;
            cv.drawRoundRect(x, y, x + s, y + s, Ui.dp(4), Ui.dp(4), line);
            String t = String.valueOf(Math.max(n, 1));
            cv.drawText(t, getWidth() / 2f, y + s / 2f - (digits.descent() + digits.ascent()) / 2f, digits);
        }
    }

    @Override
    public void paused() { send("pause", "", ""); }

    @Override
    public void closed() {
        closed = true;
        if (win != 0) Session.call(null, "win_close", win);
    }
}
