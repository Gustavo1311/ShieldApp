package com.shield.app.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shield.app.R;
import com.shield.app.ShieldNative;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Window of a program made with Shield Tools.
 * The program runs inside Shield OS and only says what to show; this class draws it and sends back
 * taps and typing. It never runs code from the program, which may send anything here.
 */
final class ScriptApp extends ShellApp {
    private final String program, name;
    private long win;
    private boolean opened, closed, failed;
    private Page page;
    private Item root;
    private String[] shown;  // last content, to draw again when the theme changes
    private int sent;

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
        try {
            show(f, fresh);
        } catch (RuntimeException e) {  // not a frame this class understands
            failed = true;
            page.body(Ui.status(c, R.drawable.ic_package, T.t("O aplicativo parou"), T.t("Ele tentou mostrar algo inválido.")));
        }
    }

    private void show(String[] f, boolean fresh) {
        shown = f;
        page.title(f[2], null);
        page.back.setVisibility(f[3].equals("1") ? View.GONE : View.VISIBLE);
        if (fresh && !f[4].isEmpty()) shell.toast(f[4]);
        Item now = new Item("root");
        List<Item> open = new ArrayList<>();
        open.add(now);
        for (int i = 5; i + 3 < f.length; i += 4) {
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
            if (x.type.equals("row")) {
                if (open.size() > 8) throw new IllegalArgumentException();
                open.add(x);
            }
            if (x.type.equals("error")) failed = true;
        }
        update(root, now, Integer.parseInt(f[1]));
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
            case "canvas":
                ((Drawing) x.view).set(x.text, x.extra);
                return;
            case "image":
                ((Drawing) x.view).single(Integer.parseInt(x.text));
                return;
            case "area": case "input": {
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
            default: ((TextView) x.view).setText(x.text);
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
            case "button":
                x.view = Ui.button(c, "", Ui.FLAT, v -> send("tap", x.id, ""));
                break;
            case "canvas": case "image": x.view = new Drawing(x); break;
            case "area": case "input": {
                EditText e = Ui.entry(c, x.text, false);
                if (x.type.equals("area")) {
                    e.setSingleLine(false);
                    e.setMinLines(5);
                    e.setGravity(Gravity.TOP);
                }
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

    // ---------------- drawings and images ----------------

    private final SparseArray<Bitmap> pictures = new SparseArray<>();

    /** Image sent by the program; arrives later the first time. */
    private Bitmap picture(int n) {
        if (pictures.indexOfKey(n) >= 0) return pictures.get(n);
        pictures.put(n, null);
        Media.async(() -> {
            byte[] d = win == 0 ? new byte[0] : ShieldNative.windowPicture(win, n);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(d, 0, d.length, o);
            o.inJustDecodeBounds = false;
            for (o.inSampleSize = 1; (long) o.outWidth * o.outHeight / o.inSampleSize / o.inSampleSize > 4000000; ) o.inSampleSize *= 2;
            Bitmap b = BitmapFactory.decodeByteArray(d, 0, d.length, o);
            Media.ui(() -> {
                pictures.put(n, b);
                redraw(root);
            });
        });
        return null;
    }

    private void redraw(Item x) {
        for (Item k : x.kids) {
            if (k.view instanceof Drawing) {
                k.view.requestLayout();
                k.view.invalidate();
            }
            redraw(k);
        }
    }

    /** Canvas of the program. Each line is a letter (what to draw) and its numbers. */
    private final class Drawing extends View {
        private final Item item;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private float w = 1, h = 1;
        private String[] lines = {};
        private int single;

        Drawing(Item item) {
            super(c);
            this.item = item;
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void set(String size, String what) {
            String[] s = size.split(" ");
            float a = Math.max(1, Float.parseFloat(s[0])), b = Math.max(1, Float.parseFloat(s[1]));
            if (a != w || b != h) requestLayout();
            w = a;
            h = b;
            lines = what.split("\n");
            invalidate();
        }

        void single(int n) {
            single = n;
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            Bitmap b = single > 0 ? picture(single) : null;
            if (b != null) {
                w = b.getWidth();
                h = b.getHeight();
            }
            int width = MeasureSpec.getSize(ws), most = Math.max(Ui.dp(80), page.body.getHeight() - Ui.dp(40));
            setMeasuredDimension(width, Math.min(most, Math.round(width * h / w)));
        }

        private float scale() { return Math.min(getWidth() / w, getHeight() / h); }

        private float left() { return (getWidth() - w * scale()) / 2; }

        @Override
        protected void onDraw(Canvas g) {
            g.translate(left(), 0);
            g.scale(scale(), scale());
            g.clipRect(0, 0, w, h);
            if (single > 0) image(g, single, 0, 0, w, h);
            paint.setColor(Theme.fg());
            for (String l : lines) {
                if (l.isEmpty()) continue;
                String[] s = l.split(" ", l.charAt(0) == 't' ? 5 : 0);
                float[] v = new float[s.length];
                try {
                    for (int i = 1; i < s.length && !(l.charAt(0) == 't' && i == 4); i++) v[i] = Float.parseFloat(s[i]);
                    line(g, l.charAt(0), s, v);
                } catch (RuntimeException e) {
                    return;  // not a drawing
                }
            }
        }

        private void line(Canvas g, char kind, String[] s, float[] v) {
            switch (kind) {
                case 'c': paint.setColor(0xFF000000 | Integer.parseInt(s[1])); break;
                case 'r': g.drawRect(v[1], v[2], v[1] + v[3], v[2] + v[4], paint); break;
                case 'o': g.drawCircle(v[1], v[2], v[3], paint); break;
                case 'l':
                    paint.setStrokeWidth(v[5]);
                    g.drawLine(v[1], v[2], v[3], v[4], paint);
                    break;
                case 'p': {
                    Path p = new Path();
                    for (int i = 1; i + 1 < v.length; i += 2) {
                        if (i == 1) p.moveTo(v[1], v[2]);
                        else p.lineTo(v[i], v[i + 1]);
                    }
                    g.drawPath(p, paint);
                    break;
                }
                case 't':
                    paint.setTextSize(v[3]);
                    g.drawText(s[4], v[1], v[2], paint);
                    break;
                case 'i': image(g, (int) v[1], v[2], v[3], v[4], v[5]); break;
            }
        }

        private void image(Canvas g, int n, float x, float y, float iw, float ih) {
            Bitmap b = picture(n);
            if (b != null) g.drawBitmap(b, null, new RectF(x, y, x + iw, y + ih), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (item.id.endsWith(":-1") || a > MotionEvent.ACTION_CANCEL) return false;
            if (a == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);  // the page does not scroll
            send("touch", item.id, (a == MotionEvent.ACTION_DOWN ? "down" : a == MotionEvent.ACTION_MOVE ? "move" : "up") + " "
                    + (e.getX() - left()) / scale() + " " + e.getY() / scale());
            return true;
        }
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
