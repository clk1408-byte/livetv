package ca.clk.home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A plain, ad-free home screen for the TV: your chosen apps, the HDMI inputs and Settings. Nothing else.
 *  - OK opens a tile.
 *  - Hold OK (or press the Menu key) on an app to move it left/right or remove it.
 *  - The "+" tile adds any installed app.
 */
public class HomeActivity extends Activity {

    // Apps shown the first time, in this order, if they are installed
    static final String[] DEFAULTS = {
        "ca.clk.livetv", "org.xbmc.kodi", "com.google.android.youtube.tv", "com.netflix.ninja",
        "com.disney.disneyplus", "com.amazon.amazonvideo.livingroom", "ca.cbc.android.cbctv",
        "com.apple.atve.androidtv.appletv", "com.tubitv"
    };
    static final int COLUMNS = 5;
    static final int BG = 0xFF0C0E12, TILE = 0xFF1B1F27, MUTED = 0xFF8B93A3, ACCENT = 0xFFE8402F;

    SharedPreferences prefs;
    PackageManager pm;
    LinearLayout content;
    TextView clock, date;
    View firstTile;
    final Handler handler = new Handler();
    final Runnable tick = new Runnable() {
        public void run() { updateClock(); handler.postDelayed(this, 15000); }
    };

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        pm = getPackageManager();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setPadding(dp(30), dp(28), dp(30), dp(24));
        page.setClipChildren(false);

        // top bar: clock and date on the right
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.END);
        top.setPadding(0, 0, dp(18), 0);
        clock = text(34, Color.WHITE, true);
        date = text(14, MUTED, false);
        top.addView(clock);
        top.addView(date);
        page.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        // room around the tiles so a selected (enlarged) tile and its white border are never cut off
        scroll.setPadding(dp(18), dp(12), dp(18), dp(24));
        scroll.setClipChildren(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        scroll.addView(content);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuild();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (firstTile != null) firstTile.requestFocus();      // Home pressed while already home: back to the first app
    }

    @Override
    public void onBackPressed() { /* this is home - nothing to go back to */ }

    void updateClock() {
        Date now = new Date();
        clock.setText(new SimpleDateFormat("h:mm", Locale.getDefault()).format(now));
        date.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now));
    }

    // ------------------------------------------------------------------ favourites

    List<String> favourites() {
        List<String> out = new ArrayList<>();
        String s = prefs.getString("favs", null);
        if (s == null) {
            for (String p : DEFAULTS) if (launchIntent(p) != null) out.add(p);
            save(out);
        } else if (!s.isEmpty()) {
            for (String p : s.split(",")) if (launchIntent(p) != null) out.add(p);   // drops uninstalled apps
        }
        return out;
    }

    void save(List<String> favs) { prefs.edit().putString("favs", TextUtils.join(",", favs)).apply(); }

    Intent launchIntent(String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        return i;
    }

    String label(String pkg) {
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
        catch (PackageManager.NameNotFoundException e) { return pkg; }
    }

    Drawable banner(String pkg) {
        try {
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i != null) { Drawable b = pm.getActivityBanner(i); if (b != null) return b; }
            Drawable b = pm.getApplicationBanner(pkg);
            if (b != null) return b;
        } catch (Exception ignored) { }
        return null;
    }

    Drawable icon(String pkg) {
        try { return pm.getApplicationIcon(pkg); } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------------ screen

    void rebuild() {
        content.removeAllViews();
        firstTile = null;
        List<View> tiles = new ArrayList<>();

        final List<String> favs = favourites();
        for (int i = 0; i < favs.size(); i++) {
            final String pkg = favs.get(i);
            final int index = i;
            View t = tile(label(pkg), banner(pkg), icon(pkg), false);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { open(launchIntent(pkg)); }
            });
            t.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { appMenu(pkg, index); return true; }
            });
            t.setOnKeyListener(new View.OnKeyListener() {
                public boolean onKey(View v, int code, KeyEvent e) {
                    if (code == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) { appMenu(pkg, index); return true; }
                    return false;
                }
            });
            tiles.add(t);
        }
        View add = tile("Add app", null, null, true);
        add.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { addMenu(); } });
        tiles.add(add);
        section("Apps", tiles);

        // HDMI inputs and Settings
        List<View> more = new ArrayList<>();
        try {
            TvInputManager tim = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
            if (tim != null) {
                for (final TvInputInfo info : tim.getTvInputList()) {
                    if (!info.isPassthroughInput()) continue;
                    if (android.os.Build.VERSION.SDK_INT >= 24 && info.isHidden(this)) continue;
                    CharSequence name = info.loadLabel(this);
                    if (android.os.Build.VERSION.SDK_INT >= 24) {
                        CharSequence custom = info.loadCustomLabel(this);
                        if (!TextUtils.isEmpty(custom)) name = custom;
                    }
                    View t = tile(String.valueOf(name), null, null, true);
                    t.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            Uri uri = TvContract.buildChannelUriForPassthroughInput(info.getId());
                            open(new Intent(Intent.ACTION_VIEW, uri));
                        }
                    });
                    more.add(t);
                }
            }
        } catch (Exception ignored) { }
        View settings = tile("Settings", null, null, true);
        settings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { open(new Intent(Settings.ACTION_SETTINGS)); }
        });
        more.add(settings);
        section("Inputs & settings", more);

        if (firstTile != null) firstTile.requestFocus();
    }

    void section(String title, List<View> tiles) {
        TextView h = text(16, MUTED, true);
        h.setText(title.toUpperCase(Locale.getDefault()));
        h.setLetterSpacing(0.08f);
        h.setPadding(dp(4), dp(18), 0, dp(10));
        content.addView(h);

        int screen = getResources().getDisplayMetrics().widthPixels;
        int gap = dp(16);
        int w = (screen - dp(96) - gap * (COLUMNS - 1)) / COLUMNS;
        int hgt = w * 9 / 16;
        LinearLayout row = null;
        for (int i = 0; i < tiles.size(); i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.bottomMargin = gap;
                content.addView(row, rp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, hgt);
            if (i % COLUMNS != 0) lp.leftMargin = gap;
            row.addView(tiles.get(i), lp);
            if (firstTile == null) firstTile = tiles.get(i);
        }
    }

    View tile(String name, Drawable banner, Drawable icon, boolean plain) {
        FrameLayout f = new FrameLayout(this);
        f.setFocusable(true);
        f.setClickable(true);
        f.setLongClickable(true);
        f.setContentDescription(name);
        final GradientDrawable bg = new GradientDrawable();
        bg.setColor(TILE);
        bg.setCornerRadius(dp(10));
        f.setBackground(bg);
        f.setClipToOutline(true);
        f.setPadding(dp(3), dp(3), dp(3), dp(3));

        if (banner != null) {
            ImageView img = new ImageView(this);
            img.setImageDrawable(banner);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            f.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            if (icon != null) {
                ImageView img = new ImageView(this);
                img.setImageDrawable(icon);
                box.addView(img, new LinearLayout.LayoutParams(dp(40), dp(40)));
            } else if (plain && "Add app".equals(name)) {
                TextView plus = text(34, Color.WHITE, false);
                plus.setText("+");
                box.addView(plus);
            }
            TextView t = text(plain ? 18 : 14, Color.WHITE, plain);
            t.setText(name);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(dp(6), dp(4), dp(6), 0);
            box.addView(t);
            f.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        f.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) {
                bg.setStroke(has ? dp(3) : 0, Color.WHITE);
                v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f).translationZ(has ? dp(8) : 0).setDuration(120).start();
            }
        });
        return f;
    }

    TextView text(int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    void open(Intent i) {
        if (i == null) { Toast.makeText(this, "That app isn't installed any more", Toast.LENGTH_SHORT).show(); rebuild(); return; }
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Couldn't open that", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ menus

    void appMenu(final String pkg, final int index) {
        final List<String> favs = favourites();
        String[] items = { "Move left", "Move right", "Remove from home screen" };
        new AlertDialog.Builder(this)
            .setTitle(label(pkg))
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    if (which == 0 && index > 0) Collections.swap(favs, index, index - 1);
                    else if (which == 1 && index < favs.size() - 1) Collections.swap(favs, index, index + 1);
                    else if (which == 2) favs.remove(pkg);
                    else return;
                    save(favs);
                    rebuild();
                    focusApp(which == 2 ? Math.max(0, index - 1) : (which == 0 ? index - 1 : index + 1));
                }
            })
            .show();
    }

    void focusApp(int i) {
        // tiles are in rows inside content; walk them in order
        int n = 0;
        for (int r = 0; r < content.getChildCount(); r++) {
            View row = content.getChildAt(r);
            if (!(row instanceof LinearLayout)) continue;
            LinearLayout lr = (LinearLayout) row;
            for (int c = 0; c < lr.getChildCount(); c++) {
                if (n++ == i) { lr.getChildAt(c).requestFocus(); return; }
            }
        }
    }

    void addMenu() {
        final List<String> favs = favourites();
        Map<String, String> apps = new LinkedHashMap<>();
        for (String cat : new String[] { Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER }) {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
            for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                String p = ri.activityInfo.packageName;
                if (p.equals(getPackageName()) || favs.contains(p) || apps.containsKey(p)) continue;
                apps.put(p, String.valueOf(ri.loadLabel(pm)));
            }
        }
        final List<Map.Entry<String, String>> list = new ArrayList<>(apps.entrySet());
        Collections.sort(list, new Comparator<Map.Entry<String, String>>() {
            public int compare(Map.Entry<String, String> a, Map.Entry<String, String> b) { return a.getValue().compareToIgnoreCase(b.getValue()); }
        });
        if (list.isEmpty()) { Toast.makeText(this, "Every app is already on the home screen", Toast.LENGTH_SHORT).show(); return; }
        String[] names = new String[list.size()];
        for (int i = 0; i < names.length; i++) names[i] = list.get(i).getValue();
        new AlertDialog.Builder(this)
            .setTitle("Add an app")
            .setItems(names, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    favs.add(list.get(which).getKey());
                    save(favs);
                    rebuild();
                    focusApp(favs.size() - 1);
                }
            })
            .show();
    }
}
