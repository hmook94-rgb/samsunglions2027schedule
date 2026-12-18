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
    private static final String GAME_LIST = "https://www.koreabaseball.com/ws/Main.asmx/GetKboGameList";
    private static final String LINEUP = "https://www.koreabaseball.com/ws/Schedule.asmx/GetLineUpAnalysis";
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

    /** 알람이 울렸을 때: 오늘 경기 정보와 라인업을 확인해 알림을 보냅니다. */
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
            String place = g.optString("S_NM", "");
            boolean home = Kbo.CODE.equals(g.optString("HOME_ID"));
            String op = home ? g.optString("AWAY_NM") : g.optString("HOME_NM");
            String label = Summary.md(d) + " vs " + op;

            // 취소
            if (!"0".equals(g.optString("CANCEL_SC_ID", "0"))) {
                String why = g.optString("CANCEL_SC_NM", "취소").trim();
                if (Notifier.firstTime(c, "cancel|" + date + "|" + time))
                    Notifier.show(c, Notifier.CH_CHANGE, 4000 + d.getDayOfYear(), "경기 취소: " + label, label + " " + time + " 경기가 " + why + "되었습니다.", date);
                return;
            }
            // 시작 시간 변경
            String newTime = g.optString("G_TM", time).trim();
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
            String gid = g.optString("G_ID");
            if (gid.isEmpty() || Notifier.alreadySent(c, "lineup|" + gid)) return;
            JSONObject lu = fetchLineup(g, home, op, place, d, time);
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

    /** KBO 경기 목록에서 그 날짜의 삼성 경기 (더블헤더면 첫 경기). */
    static JSONObject findGame(LocalDate d) throws Exception {
        String ymd = String.format("%04d%02d%02d", d.getYear(), d.getMonthValue(), d.getDayOfMonth());
        String text = Kbo.http(GAME_LIST, "leId=1&srId=0%2C1%2C3%2C4%2C5%2C7%2C9&date=" + ymd).trim();
        if (!text.startsWith("{")) return null;
        JSONArray arr = new JSONObject(text).optJSONArray("game");
        if (arr == null) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject g = arr.getJSONObject(i);
            if (Kbo.CODE.equals(g.optString("HOME_ID")) || Kbo.CODE.equals(g.optString("AWAY_ID"))) return g;
        }
        return null;
    }

    /** 라인업이 발표됐으면 정리한 JSON, 아니면 null. */
    static JSONObject fetchLineup(JSONObject g, boolean home, String op, String place, LocalDate d, String time) throws Exception {
        String body = "leId=1&srId=" + g.optInt("SR_ID", 0) + "&seasonId=" + g.optInt("SEASON_ID", d.getYear()) + "&gameId=" + g.optString("G_ID");
        String text = Kbo.http(LINEUP, body).trim();
        if (!text.startsWith("[")) return null;
        JSONArray a = new JSONArray(text);
        if (a.length() < 5 || !a.getJSONArray(0).getJSONObject(0).optBoolean("LINEUP_CK", false)) return null;
        // [1],[3] = 홈팀 / [2],[4] = 원정팀
        JSONArray homeRows = rows(a.getJSONArray(3).getString(0)), awayRows = rows(a.getJSONArray(4).getString(0));
        JSONArray mine = home ? homeRows : awayRows, theirs = home ? awayRows : homeRows;
        if (mine.length() == 0) return null;
        JSONObject lu = new JSONObject();
        lu.put("date", d.toString());
        lu.put("time", time);
        lu.put("op", op);
        lu.put("park", place);
        lu.put("home", home);
        lu.put("myStarter", (home ? g.optString("B_PIT_P_NM") : g.optString("T_PIT_P_NM")).trim());
        lu.put("opStarter", (home ? g.optString("T_PIT_P_NM") : g.optString("B_PIT_P_NM")).trim());
        lu.put("my", mine);
        lu.put("their", theirs);
        return lu;
    }

    private static JSONArray rows(String tableJson) throws Exception {
        JSONArray out = new JSONArray();
        JSONArray rs = new JSONObject(tableJson).optJSONArray("rows");
        if (rs == null) return out;
        for (int i = 0; i < rs.length(); i++) {
            JSONArray r = rs.getJSONObject(i).optJSONArray("row");
            if (r == null || r.length() < 3) continue;
            JSONObject p = new JSONObject();
            p.put("no", Kbo.strip(r.getJSONObject(0).optString("Text")));
            p.put("pos", Kbo.strip(r.getJSONObject(1).optString("Text")));
            p.put("name", Kbo.strip(r.getJSONObject(2).optString("Text")));
            out.put(p);
        }
        return out;
    }

    private static String shortPos(String pos) {
        switch (pos) {
            case "중견수": return "중";
            case "좌익수": return "좌";
            case "우익수": return "우";
            case "유격수": return "유";
            case "포수": return "포";
            case "지명타자": return "지";
            case "1루수": return "1";
            case "2루수": return "2";
            case "3루수": return "3";
            default: return pos;
        }
    }

    static String titleOf(JSONObject lu, boolean test) {
        LocalDate d = LocalDate.parse(lu.optString("date"));
        return (test ? "[테스트] " : "") + Summary.md(d) + " " + lu.optString("time") + " vs " + lu.optString("op") + " 삼성 라인업";
    }

    static String textOf(JSONObject lu) {
        StringBuilder sb = new StringBuilder();
        String ms = lu.optString("myStarter"), os = lu.optString("opStarter");
        if (!ms.isEmpty() || !os.isEmpty()) sb.append("선발 ").append(ms.isEmpty() ? "미정" : ms).append(" vs ").append(os.isEmpty() ? "미정" : os).append(" · ").append(lu.optString("park")).append('\n');
        JSONArray my = lu.optJSONArray("my");
        for (int i = 0; my != null && i < my.length(); i++) {
            JSONObject p = my.optJSONObject(i);
            if (i > 0) sb.append(i % 3 == 0 ? "\n" : "  ");
            sb.append(p.optString("no")).append(". ").append(p.optString("name")).append('(').append(shortPos(p.optString("pos"))).append(')');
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
            if (g == null) return "KBO에서 테스트 경기 정보를 받지 못했어요. 인터넷 연결을 확인해 주세요.";
            boolean home = Kbo.CODE.equals(g.optString("HOME_ID"));
            String op = home ? g.optString("AWAY_NM") : g.optString("HOME_NM");
            JSONObject lu = fetchLineup(g, home, op, g.optString("S_NM"), d, g.optString("G_TM", "18:30").trim());
            if (lu == null) return "KBO에서 테스트 라인업을 받지 못했어요.";
            save(c, d.toString(), lu);
            Notifier.show(c, Notifier.CH_LINEUP, 3999, titleOf(lu, true), textOf(lu), d.toString());
            Notifier.show(c, Notifier.CH_CHANGE, 4999, "[테스트] 경기 시간 변경: " + Summary.md(d) + " vs " + op,
                    "실제로 시간이 바뀌면 이렇게 알려드려요. 예) 경기 시작이 18:30 → 17:00(으)로 바뀌었습니다.", d.toString());
            return "알림 2개를 보냈어요. 안 오면 휴대폰 설정에서 이 앱의 알림을 켜 주세요.";
        } catch (Exception e) {
            return "테스트 중 문제가 생겼어요: " + e.getMessage();
        }
    }
}
