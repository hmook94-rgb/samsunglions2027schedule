package kr.samsung2027.schedule;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 경기 1시간 전 라인업 알림.
 * - 다음 경기 시작 60분 전에 알람을 걸고, 그때 KBO에서 오늘 경기 정보(시작 시간·취소·선발투수)와 라인업을 확인합니다.
 * - 라인업이 아직이면 경기 시작 전까지 10분마다 다시 확인합니다.
 */
public final class Lineup {
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final String EXTRA_DATE = "date", EXTRA_TIME = "time";
    private static final String PREFS = "lineups";

    private Lineup() {
    }

    // ───────── 알람 예약 ─────────

    /** 다음 경기의 라인업 확인 알람을 겁니다. games 는 날짜순. */
    static void scheduleNext(Context c, List<Game> games) {
        LocalDateTime now = LocalDateTime.now(SEOUL);
        for (Game g : games) {
            if (g.hasResult || !g.note.isEmpty()) continue;
            LocalDateTime start = startOf(g.date, g.time);
            if (start == null || !start.isAfter(now)) continue;
            LocalDateTime at = start.minusMinutes(60);
            if (at.isBefore(now)) at = now.plusSeconds(30);
            schedule(c, g.date.toString(), g.time, at);
            return;
        }
    }

    static LocalDateTime startOf(LocalDate d, String time) {
        try {
            return LocalDateTime.of(d, LocalTime.parse(time.trim()));
        } catch (Exception e) {
            return null;
        }
    }

    private static void schedule(Context c, String date, String time, LocalDateTime at) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        Intent i = new Intent(c, LineupReceiver.class).putExtra(EXTRA_DATE, date).putExtra(EXTRA_TIME, time);
        PendingIntent pi = PendingIntent.getBroadcast(c, 2001, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long ms = at.atZone(SEOUL).toInstant().toEpochMilli();
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi);
    }

    // ───────── 확인 ─────────

    /** 알람이 울렸을 때: 다음 스포츠에서 오늘 경기 정보(시작 시간·취소·선발)와 라인업을 확인해 알림을 보냅니다. */
    static void check(Context c, String date, String time) {
        LocalDate d;
        try {
            d = LocalDate.parse(date);
        } catch (Exception e) {
            return;
        }
        LocalDateTime start = startOf(d, time);
        LocalDateTime now = LocalDateTime.now(SEOUL);
        try {
            JSONObject g = findGame(d);
            if (g == null) {
                retryOrStop(c, date, time, start, now);
                return;
            }
            JSONObject game = Daum.toGame(g);
            String op = game.optString("op"), label = Summary.md(d) + " vs " + op;

            // 취소
            if (!game.optString("note").isEmpty()) {
                if (Notifier.firstTime(c, "cancel|" + date + "|" + time))
                    Notifier.show(c, Notifier.CH_CHANGE, 4000 + d.getDayOfYear(), "경기 취소: " + label, label + " " + time + " 경기가 취소되었습니다.", date);
                return;
            }
            // 시작 시간 변경
            String newTime = game.optString("time", time);
            if (!newTime.isEmpty() && !newTime.equals(time)) {
                if (Notifier.firstTime(c, "time|" + date + "|" + time + ">" + newTime))
                    Notifier.show(c, Notifier.CH_CHANGE, 4000 + d.getDayOfYear(), "경기 시간 변경: " + label, label + " 경기 시작이 " + time + " → " + newTime + "(으)로 바뀌었습니다.", date);
                time = newTime;
                start = startOf(d, time);
                LocalDateTime at = start == null ? null : start.minusMinutes(60);
                if (at != null && at.isAfter(now.plusMinutes(5))) { // 늦춰졌으면 새 시간 기준으로 다시 예약
                    schedule(c, date, time, at);
                    return;
                }
            }
            // 라인업
            String gid = String.valueOf(g.optLong("gameId"));
            if (Notifier.alreadySent(c, "lineup|" + gid)) return;
            JSONObject lu = fetchLineup(g, game, d, time);
            if (lu == null) {
                retryOrStop(c, date, time, start, now);
                return;
            }
            save(c, date, lu);
            if (Notifier.firstTime(c, "lineup|" + gid))
                Notifier.show(c, Notifier.CH_LINEUP, 3000 + d.getDayOfYear(), titleOf(lu, false), textOf(lu), date);
        } catch (Exception e) {
            retryOrStop(c, date, time, start, now);
        }
    }

    private static void retryOrStop(Context c, String date, String time, LocalDateTime start, LocalDateTime now) {
        if (start != null && now.plusMinutes(10).isBefore(start.plusMinutes(10))) schedule(c, date, time, now.plusMinutes(10));
    }

    /** 그 날짜의 삼성 경기 (다음 스포츠 원본, 더블헤더면 첫 경기). */
    static JSONObject findGame(LocalDate d) throws Exception {
        List<JSONObject> list = Daum.rawSchedule(d, d, d.getYear());
        JSONObject first = null;
        for (JSONObject g : list) if (first == null || g.optString("startTime").compareTo(first.optString("startTime")) < 0) first = g;
        return first;
    }

    /** 라인업이 발표됐으면(양 팀 1~9번) 정리한 JSON, 아니면 null. */
    static JSONObject fetchLineup(JSONObject raw, JSONObject game, LocalDate d, String time) throws Exception {
        JSONObject j = Daum.json(Daum.API + "SPORTS_GAME?gameId=" + raw.optLong("gameId") + "&detail=lineup");
        JSONObject doc = j.optJSONObject("document");
        if (doc == null) return null;
        JSONObject rc = doc.optJSONObject("relatedContents");
        JSONObject lineup = rc == null ? null : rc.optJSONObject("lineup");
        if (lineup == null) return null;
        boolean home = game.optBoolean("home");
        JSONArray mine = order(lineup.optJSONArray(home ? "home" : "away")), theirs = order(lineup.optJSONArray(home ? "away" : "home"));
        if (mine.length() < 9) return null;
        JSONObject lu = new JSONObject();
        lu.put("date", d.toString());
        lu.put("time", time);
        lu.put("op", game.optString("op"));
        lu.put("park", game.optString("park"));
        lu.put("home", home);
        lu.put("tv", game.optString("tv"));
        lu.put("myStarter", starter(doc, home ? "homeStartPitcher" : "awayStartPitcher", game.optString("myStarter")));
        lu.put("opStarter", starter(doc, home ? "awayStartPitcher" : "homeStartPitcher", game.optString("opStarter")));
        lu.put("my", mine);
        lu.put("their", theirs);
        return lu;
    }

    private static String starter(JSONObject doc, String key, String fallback) {
        JSONObject p = doc.optJSONObject(key);
        String n = p == null ? "" : p.optString("nameKo", p.optString("name", ""));
        return (n.isEmpty() ? fallback : n).trim();
    }

    /** 선발 출전 선수만 타순(1~9)대로. */
    private static JSONArray order(JSONArray all) throws Exception {
        JSONObject[] slot = new JSONObject[10];
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject p = all.getJSONObject(i);
            int no = p.optInt("battingOrder", 0);
            if (no < 1 || no > 9 || !p.optBoolean("isStarted", true) || slot[no] != null) continue;
            JSONObject o = new JSONObject();
            o.put("no", String.valueOf(no));
            o.put("name", p.optString("name", p.optString("nameKo", "")));
            o.put("pos", p.optString("positionName", ""));
            slot[no] = o;
        }
        JSONArray out = new JSONArray();
        for (int no = 1; no <= 9; no++) if (slot[no] != null) out.put(slot[no]);
        return out;
    }

    static String titleOf(JSONObject lu, boolean test) {
        LocalDate d = LocalDate.parse(lu.optString("date"));
        return (test ? "[테스트] " : "") + Summary.md(d) + " " + lu.optString("time") + " vs " + lu.optString("op") + " 삼성 라인업";
    }

    static String textOf(JSONObject lu) {
        StringBuilder sb = new StringBuilder();
        String ms = lu.optString("myStarter"), os = lu.optString("opStarter");
        if (!ms.isEmpty() || !os.isEmpty()) sb.append("선발 ").append(ms.isEmpty() ? "미정" : ms).append(" vs ").append(os.isEmpty() ? "미정" : os).append(" · ").append(lu.optString("park")).append(lu.optString("tv").isEmpty() ? "" : " · " + lu.optString("tv")).append('\n');
        JSONArray my = lu.optJSONArray("my");
        for (int i = 0; my != null && i < my.length(); i++) {
            JSONObject p = my.optJSONObject(i);
            if (i > 0) sb.append(i % 3 == 0 ? "\n" : "   ");
            sb.append(p.optString("no")).append(". ").append(p.optString("name"));
        }
        return sb.toString();
    }

    static void save(Context c, String date, JSONObject lu) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(date, lu.toString()).apply();
    }

    static String saved(Context c, String date) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.getString(date, null);
    }

    // ───────── 알림 테스트 ─────────

    /** 지난 시즌 경기(2026-04-03 삼성-KT)의 실제 라인업으로 알림을 보내 봅니다. 결과 문구를 돌려줍니다. */
    static String test(Context c) {
        try {
            LocalDate d = LocalDate.of(2026, 4, 3);
            JSONObject g = findGame(d);
            if (g == null) return "다음 스포츠에서 테스트 경기 정보를 받지 못했어요. 인터넷 연결을 확인해 주세요.";
            JSONObject game = Daum.toGame(g);
            JSONObject lu = fetchLineup(g, game, d, game.optString("time", "18:30"));
            if (lu == null) return "다음 스포츠에서 테스트 라인업을 받지 못했어요.";
            save(c, d.toString(), lu);
            Notifier.show(c, Notifier.CH_LINEUP, 3999, titleOf(lu, true), textOf(lu), d.toString());
            Notifier.show(c, Notifier.CH_CHANGE, 4999, "[테스트] 경기 시간 변경: " + Summary.md(d) + " vs " + game.optString("op"),
                    "실제로 시간이 바뀌면 이렇게 알려드려요. 예) 경기 시작이 18:30 → 17:00(으)로 바뀌었습니다.", d.toString());
            return "알림 2개를 보냈어요. 안 오면 휴대폰 설정에서 이 앱의 알림을 켜 주세요.";
        } catch (Exception e) {
            return "테스트 중 문제가 생겼어요: " + e.getMessage();
        }
    }
}
