package kr.samsung2027.schedule;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** 홈 화면 위젯: 다음 경기(홈은 파란색, 원정은 하늘색), 날짜·시간·구장, 시즌 전적과 지난 경기 결과. */
public class GamesWidget extends AppWidgetProvider {
    private static final String PREFS = "games";
    private static final String KEY = "json";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                refreshNow(app, false);
            } finally {
                pending.finish();
            }
        }).start();
    }

    /** 저장해 둔 최신 데이터(data/games.json 형식). 없으면 null. */
    public static String cached(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null);
    }

    /** 앱을 열 때 부릅니다. 시즌 전체를 KBO에서 받아오고, 끝나면 done 을 부릅니다(백그라운드 스레드). */
    public static void refresh(Context context, Runnable done) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            refreshNow(app, true);
            if (done != null) done.run();
        }).start();
    }

    /**
     * 1) 저장본이 없으면 GitHub Pages 의 기본 일정을 받고
     * 2) 휴대폰에서 KBO 홈페이지의 최신 일정·결과·순위를 받아 합친 뒤 저장하고 위젯을 다시 그립니다.
     */
    private static void refreshNow(Context app, boolean all) {
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String base = prefs.getString(KEY, null);
        if (base == null) {
            try {
                String json = download(BuildConfig.APP_URL + "data/games.json");
                parse(json); // 형식 확인
                base = json;
            } catch (Exception ignored) {
                // 인터넷이 없으면 다음에 다시
            }
        }
        String fresh = Kbo.update(base, LocalDate.now(SEOUL), all);
        String result = fresh != null ? fresh : base;
        if (result != null) prefs.edit().putString(KEY, result).apply();
        render(app, result);
        if (base != null && fresh != null) notifyChanges(app, base, fresh);
        try {
            if (result != null) Lineup.scheduleNext(app, parse(result));
        } catch (Exception ignored) {
        }
    }

    /** 오늘~모레 경기의 시작 시간이 바뀌었거나 취소되면 알림. */
    private static void notifyChanges(Context app, String before, String after) {
        try {
            List<Game> a = parse(before), b = parse(after);
            LocalDate today = LocalDate.now(SEOUL);
            for (Game n : b) {
                if (n.date.isBefore(today) || n.date.isAfter(today.plusDays(2)) || n.hasResult) continue;
                Game o = null;
                for (Game x : a) if (x.date.equals(n.date) && x.op.equals(n.op)) { o = x; break; }
                if (o == null) continue;
                String d = n.date.toString(), label = Summary.md(n.date) + " vs " + n.op;
                if (!n.note.isEmpty() && o.note.isEmpty()) {
                    if (Notifier.firstTime(app, "cancel|" + d + "|" + o.time))
                        Notifier.show(app, Notifier.CH_CHANGE, 4000 + n.date.getDayOfYear(), "경기 취소: " + label, label + " " + o.time + " 경기가 " + n.note + "되었습니다.", d);
                } else if (n.note.isEmpty() && !o.time.isEmpty() && !n.time.equals(o.time)) {
                    if (Notifier.firstTime(app, "time|" + d + "|" + o.time + ">" + n.time))
                        Notifier.show(app, Notifier.CH_CHANGE, 4000 + n.date.getDayOfYear(), "경기 시간 변경: " + label, label + " 경기 시작이 " + o.time + " → " + n.time + "(으)로 바뀌었습니다.", d);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String download(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address + "?t=" + (System.currentTimeMillis() / 600000)).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setUseCaches(false);
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    /** data/games.json 의 standing.rank. 개막 전이나 없으면 0. */
    static int parseRank(String json) {
        try {
            JSONObject st = new JSONObject(json).optJSONObject("standing");
            return st == null ? 0 : st.optInt("rank", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    static List<Game> parse(String json) throws Exception {
        JSONArray arr = new JSONObject(json).getJSONArray("games");
        List<Game> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            JSONObject r = o.optJSONObject("result");
            list.add(new Game(
                    LocalDate.parse(o.getString("date")),
                    o.optString("time", ""),
                    o.optBoolean("home", false),
                    o.optString("op", ""),
                    o.optString("park", ""),
                    r != null,
                    r != null ? r.optInt("my", 0) : 0,
                    r != null ? r.optInt("op", 0) : 0,
                    r != null ? r.optString("w", "") : "",
                    o.optString("note", "")));
        }
        list.sort((a, b) -> {
            int c = a.date.compareTo(b.date);
            return c != 0 ? c : a.time.compareTo(b.time);
        });
        return list;
    }

    private static void render(Context app, String json) {
        AppWidgetManager manager = AppWidgetManager.getInstance(app);
        Summary s = null;
        if (json != null) {
            try {
                s = Summary.of(parse(json), LocalDate.now(SEOUL), parseRank(json));
            } catch (Exception ignored) {
            }
        }
        Class<?>[] kinds = {GamesWidget.class, WideWidget.class, RowSmallWidget.class, RowWideWidget.class};
        for (int k = 0; k < kinds.length; k++) {
            int[] ids = manager.getAppWidgetIds(new ComponentName(app, kinds[k]));
            if (ids != null && ids.length > 0) manager.updateAppWidget(ids, build(app, s, k));
        }
    }

    private static final int SMALL = 0, WIDE = 1, ROW2 = 2, ROW4 = 3;

    private static RemoteViews build(Context app, Summary s, int kind) {
        int[] layouts = {R.layout.widget, R.layout.widget_wide, R.layout.widget_row2, R.layout.widget_row4};
        RemoteViews v = new RemoteViews(app.getPackageName(), layouts[kind]);
        boolean wide = kind == WIDE;
        boolean full = kind == SMALL || kind == WIDE;      // label, park 가 있는 위젯
        boolean hasFoot = kind != ROW2, hasEmblem = kind != ROW2;

        boolean home = s == null || s.next == null || s.next.home;
        int ink = home ? Color.WHITE : Color.parseColor("#0A2C63");
        int soft = home ? Color.parseColor("#CCFFFFFF") : Color.parseColor("#B30A2C63");
        v.setInt(R.id.root, "setBackgroundResource", home ? R.drawable.bg_home : R.drawable.bg_away);
        v.setInt(R.id.tag, "setBackgroundResource", home ? R.drawable.tag_home : R.drawable.tag_away);
        if (hasEmblem) v.setImageViewResource(R.id.emblem, home ? R.drawable.emblem_home : R.drawable.emblem_away);
        v.setTextColor(R.id.tag, home ? Color.parseColor("#074CA1") : Color.WHITE);
        v.setTextColor(R.id.hero, ink);
        v.setTextColor(R.id.date, home ? Color.parseColor("#FFD23F") : Color.parseColor("#0A2C63"));
        if (full) {
            v.setTextColor(R.id.label, soft);
            v.setTextColor(R.id.park, ink);
        }
        if (hasFoot) v.setTextColor(R.id.foot, soft);

        if (s == null) {
            v.setTextViewText(R.id.tag, "");
            v.setTextViewText(R.id.hero, "일정 받는 중");
            v.setTextViewText(R.id.date, "");
            if (full) v.setTextViewText(R.id.park, "");
            if (hasFoot) v.setTextViewText(R.id.foot, full ? "인터넷에 연결되면 표시됩니다" : "");
        } else {
            boolean today = s.next != null && s.next.date.equals(s.today);
            v.setTextViewText(R.id.tag, s.tagText());
            v.setTextViewText(R.id.hero, s.heroText());
            if (full) {
                v.setTextViewText(R.id.label, today ? "오늘 경기" : "삼성 라이온즈");
                v.setTextViewText(R.id.date, s.dateText());
                v.setTextViewText(R.id.park, s.parkText());
                v.setTextViewText(R.id.foot, s.next == null ? s.recordText() : s.footText());
            } else if (kind == ROW4) {
                v.setTextViewText(R.id.date, s.next == null ? "" : s.dateText() + " · " + s.parkText());
                v.setTextViewText(R.id.foot, s.next == null ? s.recordText() : s.shortFoot());
            } else {
                v.setTextViewText(R.id.date, s.dateText());
            }
        }

        if (wide) {
            v.setInt(R.id.box, "setBackgroundResource", home ? R.drawable.box_home : R.drawable.box_away);
            v.setTextColor(R.id.listTitle, soft);
            java.util.List<Game> next = s == null ? new java.util.ArrayList<>() : s.upcoming(3);
            int[] rows = {R.id.row1, R.id.row2, R.id.row3};
            for (int i = 0; i < rows.length; i++) {
                v.setTextColor(rows[i], ink);
                v.setTextViewText(rows[i], i < next.size() ? Summary.rowText(next.get(i)) : (i == 0 && s != null ? "남은 일정은 KBO 발표 후" : ""));
            }
        }

        Intent open = new Intent(app, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(app, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }
}
