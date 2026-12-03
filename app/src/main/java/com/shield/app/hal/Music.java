package com.shield.app.hal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;

import com.shield.app.ui.Media;
import com.shield.app.ui.Session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Motor da musica. Fica no APK porque o Android so deixa tocar com a tela apagada
 * a partir de um servico do proprio aplicativo. Usado sempre na thread principal.
 */
public final class Music {
    public static final class Track {
        public final String path, title, artist, album;
        public final long duration;

        public Track(String path, String title, String artist, String album, long duration) {
            this.path = path;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.duration = duration;
        }
    }

    private static Music self;

    public static Music get(Context c) {
        if (self == null) self = new Music(c.getApplicationContext());
        return self;
    }

    static Music running() { return self; }

    public static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;

    private final Context ctx;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final List<Track> queue = new ArrayList<>();
    private List<Track> original = Collections.emptyList();
    private int at, repeat, request, failures;
    private boolean shuffle, ready, resumeOnGain, wanted;
    private MediaPlayer player;
    MediaSession session;
    /** Avisado quando a musica ou o estado muda. */
    public Runnable listener;
    /** Avisado quando um arquivo nao pode ser tocado. */
    public java.util.function.Consumer<Track> failed;

    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) { pause(); }
    };

    private Music(Context c) {
        ctx = c;
        audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes()).setOnAudioFocusChangeListener(f -> {
            if (f == AudioManager.AUDIOFOCUS_GAIN) {
                if (resumeOnGain) resume();
            } else if (f != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                boolean again = f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && wanted;
                pause();
                resumeOnGain = again;
            }
        }).build();
    }

    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    public Track track() { return queue.isEmpty() ? null : queue.get(at); }

    public boolean playing() { return wanted; }

    public boolean shuffle() { return shuffle; }

    public int repeat() { return repeat; }

    public int position() { return ready ? player.getCurrentPosition() : 0; }

    public int duration() { return ready ? Math.max(0, player.getDuration()) : 0; }

    public void play(List<Track> list, int index) {
        original = new ArrayList<>(list);
        queue.clear();
        queue.addAll(list);
        at = index;
        if (shuffle) mix();
        failures = 0;
        load();
    }

    private void mix() {
        Track now = track();
        Collections.shuffle(queue);
        if (now == null) return;
        queue.remove(now);
        queue.add(0, now);
        at = 0;
    }

    public void shuffle(boolean on) {
        shuffle = on;
        if (on) mix();
        else {
            Track now = track();
            queue.clear();
            queue.addAll(original);
            at = Math.max(0, queue.indexOf(now));
        }
        changed();
    }

    public void repeat(int mode) {
        repeat = mode;
        changed();
    }

    private void load() {
        Track t = track();
        if (t == null) return;
        release();
        int id = ++request;
        wanted = true;
        if (session == null) openSession();
        ctx.startService(new Intent(ctx, MusicService.class));
        changed();
        Session.call(r -> {
            if (id != request) {
                if (r.ok()) close(Session.adopt(r));
                return;
            }
            if (!r.ok()) {
                broken(t);
                return;
            }
            MediaPlayer p = player = new MediaPlayer();
            ParcelFileDescriptor f = Session.adopt(r);
            try {
                p.setAudioAttributes(attributes());
                p.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
                p.setOnPreparedListener(x -> {
                    if (id != request) return;
                    ready = true;
                    failures = 0;
                    if (wanted) resume();
                    else changed();
                });
                p.setOnCompletionListener(x -> {
                    if (id == request) finished();
                });
                p.setOnErrorListener((x, what, extra) -> {
                    if (id == request) broken(t);
                    return true;
                });
                p.setDataSource(f.getFileDescriptor());
                p.prepareAsync();
            } catch (Exception e) {
                broken(t);
            } finally {
                close(f);  // o MediaPlayer guarda a propria copia
            }
        }, "fd", t.path);
    }

    private static void close(ParcelFileDescriptor f) {
        try {
            f.close();
        } catch (java.io.IOException ignored) {
        }
    }

    private void broken(Track t) {
        if (failed != null) failed.accept(t);
        release();
        if (++failures < queue.size() && at + 1 < queue.size()) {
            at++;
            load();
        } else {
            wanted = false;
            changed();
        }
    }

    private void finished() {
        if (repeat == REPEAT_ONE) {
            player.seekTo(0);
            player.start();
            changed();
        } else if (at + 1 < queue.size() || repeat == REPEAT_ALL) next();
        else {
            wanted = false;
            player.seekTo(0);
            changed();
        }
    }

    public void resume() {
        if (track() == null) return;
        if (!ready) {
            if (player == null) load();
            else wanted = true;
            return;
        }
        resumeOnGain = false;
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            wanted = false;
            changed();
            return;
        }
        if (!listening) ctx.registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        listening = true;
        wanted = true;
        player.start();
        changed();
    }

    private boolean listening;

    public void pause() {
        wanted = resumeOnGain = false;
        if (ready && player.isPlaying()) player.pause();
        quiet();
        changed();
    }

    private void quiet() {
        if (listening) ctx.unregisterReceiver(unplugged);
        listening = false;
    }

    public void toggle() {
        if (wanted) pause();
        else resume();
    }

    public void next() {
        if (queue.isEmpty()) return;
        at = (at + 1) % queue.size();
        load();
    }

    /** Depois dos primeiros segundos, volta ao comeco da mesma musica. */
    public void previous() {
        if (queue.isEmpty()) return;
        if (position() > 4000) {
            seek(0);
            return;
        }
        at = (at + queue.size() - 1) % queue.size();
        load();
    }

    public void seek(int ms) {
        if (!ready) return;
        player.seekTo(ms);
        changed();
    }

    private void release() {
        ready = false;
        if (player != null) player.release();
        player = null;
    }

    public void stop() {
        request++;
        wanted = resumeOnGain = false;
        release();
        quiet();
        queue.clear();
        original = Collections.emptyList();
        at = 0;
        audio.abandonAudioFocusRequest(focus);
        if (session != null) session.release();
        session = null;
        ctx.stopService(new Intent(ctx, MusicService.class));
        if (listener != null) listener.run();
    }

    private void openSession() {
        session = new MediaSession(ctx, "Shield OS");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onSeekTo(long ms) { seek((int) ms); }
            @Override public void onStop() { pause(); }
        });
        session.setActive(true);
    }

    private Track described;
    private int describedLength;
    Bitmap cover;

    private void changed() {
        Track t = track();
        if (session != null && t != null) {
            if (t != described) {
                cover = null;
                described = t;
                describedLength = 0;
                describe();
                Media.async(() -> {
                    Bitmap b = Media.still(t.path, 512);
                    Media.ui(() -> {
                        if (b == null || described != t || session == null) return;
                        cover = b;
                        describe();
                        MusicService.refresh();
                    });
                });
            } else if (describedLength != duration()) describe();
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                    .setState(wanted ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(), wanted && ready ? 1 : 0).build());
        }
        MusicService.refresh();
        if (listener != null) listener.run();
    }

    private void describe() {
        describedLength = duration();
        MediaMetadata.Builder m = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, described.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, described.artist).putLong(MediaMetadata.METADATA_KEY_DURATION, describedLength);
        if (cover != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover);
        session.setMetadata(m.build());
    }
}
