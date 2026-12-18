package kr.samsung2027.schedule;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 다음(Daum) 스포츠에서 삼성 경기 일정·결과·순위·라인업을 휴대폰에서 직접 받아옵니다.
 * (KBO 공식 홈페이지의 데이터 주소는 KBO 화면 밖에서 온 요청을 막습니다.)
 */
public final class Daum {
    static final String TEAM = "삼성", CODE = "SS";
    static final String API = "https://sports.daum.net/api/arms/";

    private Daum() {
    }

    static String http(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "samsung-schedule-app/1.0 (Android)");
        c.setRequestProperty("Accept", "application/json");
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

    static JSONObject json(String address) throws Exception {
        String t = http(address).trim();
        if (!t.startsWith("{")) throw new Exception("데이터 형식이 아님");
        return new JSONObject(t);
    }

    static String parkOf(String field) {
        String f = field == null ? "" : field.replace(" ", "");
        String[][] map = {{"잠실", "잠실"}, {"대구", "대구"}, {"랜더스", "문학"}, {"인천", "문학"}, {"문학", "문학"}, {"챔피언스", "광주"}, {"광주", "광주"},
                {"수원", "수원"}, {"위즈파크", "수원"}, {"사직", "사직"}, {"창원", "창원"}, {"NC파크", "창원"}, {"대전", "대전"}, {"한화생명", "대전"},
                {"고척", "고척"}, {"포항", "포항"}, {"울산", "울산"}, {"청주", "청주"}};
        for (String[] m : map) if (f.contains(m[0])) return m[1];
        return field == null ? "" : field.split(" ")[0];
    }

    private static String hhmm(String t) {
        return t != null && t.length() >= 4 ? t.substring(0, 2) + ":" + t.substring(2, 4) : (t == null ? "" : t);
    }

    static String ymd(LocalDate d) {
        return String.format("%04d%02d%02d", d.getYear(), d.getMonthValue(), d.getDayOfMonth());
    }

    /** 기간 일정(원본, 삼성 경기만, 정규시즌만). */
    static List<JSONObject> rawSchedule(LocalDate from, LocalDate to, int season) throws Exception {
        JSONObject j = json(API + "SPORTS_SCHEDULE?leagueCode=kbo&fromDate=" + ymd(from) + "&toDate=" + ymd(to) + "&seasonKey=" + season);
        List<JSONObject> out = new ArrayList<>();
        JSONObject doc = j.optJSONObject("document");
        JSONObject sch = doc == null ? null : doc.optJSONObject("schedule");
        if (sch == null) return out;
        Iterator<String> days = sch.keys();
        while (days.hasNext()) {
            JSONArray list = sch.optJSONArray(days.next());
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject g = list.getJSONObject(i);
                if (!TEAM.equals(g.optString("homeTeamName")) && !TEAM.equals(g.optString("awayTeamName"))) continue;
                JSONObject type = g.optJSONObject("gameType");
                if (type != null && type.optInt("gameTypeId", 2) != 2) continue;
                out.add(g);
            }
        }
        return out;
    }

    /** 원본 경기 → 앱 형식(data/games.json 과 같음). */
    static JSONObject toGame(JSONObject g) throws Exception {
        boolean home = TEAM.equals(g.optString("homeTeamName"));
        String d = g.optString("startDate"), status = g.optString("gameStatus").toUpperCase();
        JSONObject o = new JSONObject();
        o.put("date", d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8));
        o.put("time", hhmm(g.optString("startTime")));
        o.put("home", home);
        o.put("op", home ? g.optString("awayTeamName") : g.optString("homeTeamName"));
        o.put("park", parkOf(g.optString("fieldName")));
        String hr = g.isNull("homeResult") ? "" : g.optString("homeResult"), ar = g.isNull("awayResult") ? "" : g.optString("awayResult");
        if ("END".equals(status) && !hr.isEmpty() && !ar.isEmpty()) {
            int my = Integer.parseInt(home ? hr : ar), op = Integer.parseInt(home ? ar : hr);
            JSONObject r = new JSONObject();
            r.put("my", my);
            r.put("op", op);
            r.put("w", my > op ? "승" : my < op ? "패" : "무");
            o.put("result", r);
        } else {
            o.put("result", JSONObject.NULL);
        }
        o.put("note", "CANCEL".equals(status) ? "경기취소" : "SUSPENDED".equals(status) ? "서스펜디드" : "");
        JSONObject op = g.optJSONObject("op");
        o.put("tv", op == null ? "" : op.optString("broadcast", ""));
        o.put("daumId", g.optLong("gameId"));
        o.put("myStarter", g.isNull(home ? "homeStartPitcher" : "awayStartPitcher") ? "" : g.optString(home ? "homeStartPitcher" : "awayStartPitcher"));
        o.put("opStarter", g.isNull(home ? "awayStartPitcher" : "homeStartPitcher") ? "" : g.optString(home ? "awayStartPitcher" : "homeStartPitcher"));
        return o;
    }

    /** 팀 순위표의 삼성 줄. */
    static JSONObject standing(int season) throws Exception {
        JSONObject j = json(API + "SPORTS_TEAM_RANK?leagueCode=kbo&seasonKey=" + season);
        JSONObject doc = j.optJSONObject("document");
        JSONArray list = doc == null ? null : doc.optJSONArray("list");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject t = list.getJSONObject(i);
            if (!CODE.equals(t.optString("cpTeamId")) && !TEAM.equals(t.optString("shortNameKo"))) continue;
            JSONObject r = t.optJSONObject("rank");
            if (r == null || r.optInt("rank", 0) == 0) return null;
            JSONObject st = new JSONObject();
            st.put("rank", r.optInt("rank"));
            st.put("games", r.optInt("game"));
            st.put("w", r.optInt("win"));
            st.put("l", r.optInt("loss"));
            st.put("d", r.optInt("draw"));
            st.put("pct", String.valueOf(r.opt("wpct")));
            st.put("gb", r.optString("gb").replaceAll("\\.0$", ""));
            st.put("streak", r.optString("streak"));
            st.put("date", String.valueOf(season));
            return st;
        }
        return null;
    }

    /**
     * base(data/games.json 형식)에 다음 스포츠 최신 일정·결과·순위를 합칩니다.
     * all=true 면 시즌 전체 달을, 아니면 지난달과 이번 달만. 하나라도 받으면 새 JSON, 아니면 null.
     */
    static String update(String base, LocalDate today, boolean all) {
        try {
            JSONObject data = base != null ? new JSONObject(base) : new JSONObject();
            int season = data.optInt("season", 2027);
            JSONArray old = data.optJSONArray("games");
            if (old == null) old = new JSONArray();

            List<Integer> months = new ArrayList<>();
            if (all || old.length() == 0) {
                for (int m = 3; m <= 11; m++) months.add(m);
            } else {
                if (today.getYear() != season) return null;
                int cur = today.getMonthValue();
                if (cur - 1 >= 3) months.add(cur - 1);
                if (cur >= 3 && cur <= 11) months.add(cur);
                if (months.isEmpty()) return null;
            }

            List<JSONObject> fresh = new ArrayList<>();
            List<Integer> got = new ArrayList<>();
            for (int m : months) {
                try {
                    LocalDate from = LocalDate.of(season, m, 1);
                    for (JSONObject g : rawSchedule(from, from.withDayOfMonth(from.lengthOfMonth()), season)) fresh.add(toGame(g));
                    got.add(m);
                } catch (Exception ignored) {
                }
            }
            if (got.isEmpty()) return null;

            List<JSONObject> merged = new ArrayList<>();
            for (int i = 0; i < old.length(); i++) {
                JSONObject g = old.getJSONObject(i);
                int m = Integer.parseInt(g.optString("date", "0000-00").substring(5, 7));
                if (!got.contains(m)) merged.add(g);
            }
            merged.addAll(fresh);
            merged.sort((a, b) -> {
                int c = a.optString("date").compareTo(b.optString("date"));
                return c != 0 ? c : a.optString("time").compareTo(b.optString("time"));
            });
            boolean anyResult = false;
            JSONArray arr = new JSONArray();
            for (JSONObject g : merged) {
                arr.put(g);
                if (g.optJSONObject("result") != null) anyResult = true;
            }
            data.put("team", TEAM);
            data.put("season", season);
            data.put("source", "다음 스포츠");
            data.put("games", arr);
            data.put("updated", java.time.Instant.now().toString());
            if (anyResult) {
                try {
                    JSONObject st = standing(season);
                    if (st != null) data.put("standing", st);
                } catch (Exception ignored) {
                }
            }
            return data.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
