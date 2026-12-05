package com.hishamads.gambar.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** مشغّل أغاني الفلاش (USB): يبحث عن الأغاني في كل وحدات التخزين ويشغّلها بنفسه. */
public class UsbPlayer {
    public interface Listener { void changed(); }

    private static final String[] EXT = {".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus", ".amr", ".3gp", ".mka", ".wma"};
    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Listener listener;
    public final List<File> tracks = new ArrayList<>();
    private List<Integer> order = new ArrayList<>();
    public int idx = -1;
    private MediaPlayer mp;
    private boolean prepared;
    public boolean shuffle;
    /** 0 = تكرار الكل، 1 = تكرار الأغنية، 2 = بدون تكرار. */
    public int repeat;
    public volatile boolean scanning;
    public String title = "", artist = "", status = "";
    public Bitmap cover;
    private boolean resumeDone;

    public UsbPlayer(Context c) {
        ctx = c.getApplicationContext();
        prefs = ctx.getSharedPreferences("gambar", Context.MODE_PRIVATE);
        shuffle = prefs.getBoolean("usbShuffle", false);
        repeat = prefs.getInt("usbRepeat", 0);
    }

    public void setListener(Listener l) { listener = l; }

    private void changed() { ui.post(() -> { if (listener != null) listener.changed(); }); }

    /** أماكن التخزين الخارجية (الفلاش، بطاقة الذاكرة). */
    private List<File> roots() {
        List<File> r = new ArrayList<>();
        for (String base : new String[]{"/storage", "/mnt/media_rw", "/mnt/usb_storage", "/mnt"}) {
            File[] fs = new File(base).listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.equals("emulated") || n.equals("self") || n.equals("sdcard") || n.equals("secure") || n.equals("asec")
                        || n.equals("obb") || n.equals("runtime") || n.equals("user") || n.equals("appfuse") || n.equals("expand")
                        || n.equals("media_rw") || n.equals("vendor")) continue;
                if (!f.isDirectory() || !f.canRead()) continue;
                boolean dup = false;
                for (File x : r) if (x.getName().equals(f.getName())) dup = true;
                if (!dup) r.add(f);
            }
        }
        return r;
    }

    public void scan() {
        if (scanning) return;
        scanning = true;
        status = "يبحث عن الأغاني…";
        changed();
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            List<File> rs = roots();
            for (File root : rs) walk(root, 0, found);
            Collections.sort(found, (a, b) -> a.getAbsolutePath().compareToIgnoreCase(b.getAbsolutePath()));
            ui.post(() -> {
                String cur = idx >= 0 && idx < tracks.size() ? tracks.get(idx).getAbsolutePath() : null;
                tracks.clear();
                tracks.addAll(found);
                idx = -1;
                if (cur != null) for (int i = 0; i < tracks.size(); i++) if (tracks.get(i).getAbsolutePath().equals(cur)) idx = i;
                rebuildOrder();
                scanning = false;
                status = tracks.isEmpty() ? (rs.isEmpty() ? "ما فيه فلاش موصّل" : "ما لقيت أغاني في الفلاش") : tracks.size() + " أغنية";
                changed();
            });
        }, "usb-scan").start();
    }

    private void walk(File d, int depth, List<File> out) {
        if (depth > 8 || out.size() > 5000) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".") || n.equalsIgnoreCase("Android") || n.equalsIgnoreCase("LOST.DIR")) continue;
            if (f.isDirectory()) walk(f, depth + 1, out);
            else {
                String l = n.toLowerCase(Locale.ROOT);
                for (String e : EXT) if (l.endsWith(e)) { out.add(f); break; }
            }
        }
    }

    private void rebuildOrder() {
        order = new ArrayList<>();
        for (int i = 0; i < tracks.size(); i++) order.add(i);
        if (shuffle) Collections.shuffle(order, new Random());
    }

    public void setShuffle(boolean s) { shuffle = s; prefs.edit().putBoolean("usbShuffle", s).apply(); rebuildOrder(); changed(); }

    public void cycleRepeat() { repeat = (repeat + 1) % 3; prefs.edit().putInt("usbRepeat", repeat).apply(); changed(); }

    public boolean isPlaying() { try { return mp != null && prepared && mp.isPlaying(); } catch (Throwable e) { return false; } }

    public int pos() { try { return mp != null && prepared ? mp.getCurrentPosition() : 0; } catch (Throwable e) { return 0; } }

    public int dur() { try { return mp != null && prepared ? mp.getDuration() : 0; } catch (Throwable e) { return 0; } }

    public void seekFrac(float f) { try { if (mp != null && prepared) mp.seekTo((int) (dur() * Math.max(0, Math.min(1, f)))); } catch (Throwable ignored) { } changed(); }

    public void play(int i) { play(i, 0); }

    private void play(int i, int startMs) {
        if (i < 0 || i >= tracks.size()) return;
        idx = i;
        File f = tracks.get(i);
        release();
        title = f.getName().replaceAll("\\.[^.]+$", "");
        artist = f.getParentFile() != null ? f.getParentFile().getName() : "";
        cover = null;
        status = "";
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnPreparedListener(m -> { prepared = true; if (startMs > 0) m.seekTo(startMs); m.start(); changed(); });
            mp.setOnCompletionListener(m -> onDone());
            mp.setOnErrorListener((m, w, x) -> { status = "تعذّر تشغيل الملف"; changed(); ui.postDelayed(this::next, 800); return true; });
            mp.prepareAsync();
        } catch (Throwable e) {
            status = "تعذّر تشغيل الملف";
        }
        prefs.edit().putString("usbLast", f.getAbsolutePath()).putInt("usbLastPos", startMs).apply();
        meta(f);
        changed();
    }

    private void meta(File f) {
        new Thread(() -> {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(f.getAbsolutePath());
                String t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                String a = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                byte[] pic = r.getEmbeddedPicture();
                Bitmap b = pic != null ? BitmapFactory.decodeByteArray(pic, 0, pic.length) : null;
                ui.post(() -> {
                    if (idx < 0 || idx >= tracks.size() || !tracks.get(idx).equals(f)) return;
                    if (t != null && !t.trim().isEmpty()) title = t.trim();
                    if (a != null && !a.trim().isEmpty()) artist = a.trim();
                    cover = b;
                    changed();
                });
            } catch (Throwable ignored) {
            } finally { try { r.release(); } catch (Throwable ignored) { } }
        }, "usb-meta").start();
    }

    private void onDone() {
        if (repeat == 1) { play(idx); return; }
        int k = order.indexOf(idx);
        if (k + 1 >= order.size() && repeat == 2) { prepared = false; changed(); return; }
        next();
    }

    public void toggle() {
        if (tracks.isEmpty()) { scan(); return; }
        if (mp == null || !prepared) {
            if (!resumeDone) {
                resumeDone = true;
                String last = prefs.getString("usbLast", "");
                for (int i = 0; i < tracks.size(); i++) if (tracks.get(i).getAbsolutePath().equals(last)) { play(i, prefs.getInt("usbLastPos", 0)); return; }
            }
            play(idx >= 0 ? idx : order.isEmpty() ? 0 : order.get(0));
            return;
        }
        if (mp.isPlaying()) { mp.pause(); savePos(); } else mp.start();
        changed();
    }

    public void pause() { try { if (isPlaying()) { mp.pause(); savePos(); changed(); } } catch (Throwable ignored) { } }

    private void savePos() { prefs.edit().putInt("usbLastPos", pos()).apply(); }

    public void next() {
        if (tracks.isEmpty()) return;
        int k = order.indexOf(idx);
        play(order.get((k + 1) % order.size()));
    }

    public void prev() {
        if (tracks.isEmpty()) return;
        if (pos() > 3000) { mp.seekTo(0); changed(); return; }
        int k = order.indexOf(idx);
        play(order.get((k - 1 + order.size()) % order.size()));
    }

    private void release() {
        prepared = false;
        if (mp != null) { try { mp.release(); } catch (Throwable ignored) { } mp = null; }
    }

    public void stop() { savePos(); release(); changed(); }
}
