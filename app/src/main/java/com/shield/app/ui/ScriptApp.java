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
import android.widget.EditText;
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
    private long win;
    private boolean opened, closed, failed;
    private Page page;
    private Item root;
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

    ScriptApp(Shell s, String program, String name) {
        super(s);
        this.program = program;
        this.name = name;
    }

    @Override
    protected boolean splits() { return false; }

    @Override
    public void start() {
        page = page(name);
        root = new Item("root");
        root.box = Ui.column(c);
        ScrollView s = Ui.page(c, root.box);
        push(page.body(s));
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
        }, "win_open", program);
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
        for (int i = 5; i + 3 < f.length; i += 4) {
            if (f[i].equals("pageimg")) continue;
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
            if (x.type.equals("row")) open.add(x);
            if (x.type.equals("error")) failed = true;
        }
        update(root, now, Integer.parseInt(f[1]));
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
        if (!parent.type.equals("row")) return Ui.wide(x.type.equals("title") || x.type.equals("text") ? 8 : 10);
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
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
                x.view = Ui.button(c, "", Ui.FLAT, v -> send("tap", x.id, ""));
                break;
            case "input": case "password": {
                EditText e = Ui.entry(c, x.text, x.type.equals("password"));
                e.setText(x.extra);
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
                if (!x.id.endsWith(":-1")) t.setOnClickListener(v -> send("tap", x.id, ""));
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
        if (shown == null || failed || shown[3].equals("1")) return false;
        shell.hideKeyboard();
        send("back", "", "");
        return true;
    }

    @Override
    public void resumed() { send("resume", "", ""); }

    @Override
    public void paused() { send("pause", "", ""); }

    @Override
    public void closed() {
        closed = true;
        if (win != 0) Session.call(null, "win_close", win);
    }
}
