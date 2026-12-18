package kr.samsung2027.schedule;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KBO 공식 홈페이지에서 삼성 경기 일정·결과와 팀 순위를 휴대폰에서 직접 받아옵니다.
 * (KBO는 해외 서버의 접속에는 에러 페이지를 보내서, GitHub 대신 앱이 직접 받습니다.)
 */
public final class Kbo {
    static final String TEAM = "삼성", CODE = "SS";
    private static final String SCHEDULE = "https://www.koreabaseball.com/ws/Schedule.asmx/GetScheduleList";
    private static final String RANK = "https://www.koreabaseball.com/Record/TeamRank/TeamRankDaily.aspx";
    private static final Pattern PLAY = Pattern.compile("^<span>([^<]*)</span><em>(.*)</em><span>([^<]*)</span>$", Pattern.DOTALL);
    private static final Pattern SCORE = Pattern.compile("<span class=\"\\w+\">(\\d+)</span>");
    private static final Pattern DAY = Pattern.compile("^(\\d+)\\.(\\d+)");
    private static final Pattern RANK_DATE = Pattern.compile("lblSearchDateTitle\"[^>]*>(\\d{4})\\.(\\d{2})\\.(\\d{2})<");
    private static final Pattern TD = Pattern.compile("<td[^>]*>([\\s\\S]*?)</td>");

    private Kbo() {
    }

    static String strip(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String str(JSONObject o, String key) {
        return o == null || o.isNull(key) ? "" : o.optString(key, "");
    }

    /** 한 달 치 일정 JSON(KBO 형식)을 앱 형식의 경기 목록으로 바꿉니다. */
    static List<JSONObject> parseMonth(JSONObject json, int year) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        JSONArray rows = json.optJSONArray("rows");
        if (rows == null) return out;
        String date = null;
        for (int i = 0; i < rows.length(); i++) {
            JSONArray row = rows.getJSONObject(i).optJSONArray("row");
            if (row == null || row.length() == 0) continue;
            int off = 0;
            if ("day".equals(str(row.optJSONObject(0), "Class"))) {
                Matcher m = DAY.matcher(strip(str(row.optJSONObject(0), "Text")));
                if (m.find()) date = String.format("%d-%02d-%02d", year, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                off = 1;
            }
            String play = null;
            for (int k = off; k < row.length(); k++) {
                if ("play".equals(str(row.optJSONObject(k), "Class"))) {
                    play = str(row.optJSONObject(k), "Text");
                    break;
                }
            }
            if (play == null || date == null) continue;
            Matcher m = PLAY.matcher(play);
            if (!m.find()) continue;
            String away = m.group(1).trim(), home = m.group(3).trim();
            if (!TEAM.equals(away) && !TEAM.equals(home)) continue;
            boolean isHome = TEAM.equals(home);
            List<Integer> sc = new ArrayList<>();
            Matcher s = SCORE.matcher(m.group(2));
            while (s.find()) sc.add(Integer.parseInt(s.group(1)));

            JSONObject g = new JSONObject();
            g.put("date", date);
            g.put("time", strip(str(row.optJSONObject(off), "Text")));
            g.put("home", isHome);
            g.put("op", isHome ? away : home);
            g.put("park", strip(str(row.optJSONObject(off + 6), "Text")));
            if (sc.size() == 2) {
                int my = isHome ? sc.get(1) : sc.get(0), op = isHome ? sc.get(0) : sc.get(1);
                JSONObject r = new JSONObject();
                r.put("my", my);
                r.put("op", op);
                r.put("w", my > op ? "승" : my < op ? "패" : "무");
                g.put("result", r);
            } else {
                g.put("result", JSONObject.NULL);
            }
            String note = strip(str(row.optJSONObject(off + 7), "Text"));
            g.put("note", "-".equals(note) ? "" : note);
            out.add(g);
        }
        return out;
    }

    /** 팀 순위 표에서 삼성 줄. 표의 날짜가 이번 시즌이 아니면(개막 전) null. */
    static JSONObject parseStanding(String html, int season) throws Exception {
        Matcher d = RANK_DATE.matcher(html);
        if (!d.find() || Integer.parseInt(d.group(1)) != season) return null;
        int t = html.indexOf("class=\"tData\"");
        if (t < 0) return null;
        String table = html.substring(t);
        int end = table.indexOf("</table>");
        if (end > 0) table = table.substring(0, end);
        String[] trs = table.split("<tr");
        for (int i = 1; i < trs.length; i++) {
            List<String> td = new ArrayList<>();
            Matcher m = TD.matcher(trs[i]);
            while (m.find()) td.add(strip(m.group(1)));
            if (td.size() < 10 || !TEAM.equals(td.get(1))) continue;
            JSONObject st = new JSONObject();
            st.put("rank", Integer.parseInt(td.get(0)));
            st.put("w", Integer.parseInt(td.get(3)));
            st.put("l", Integer.parseInt(td.get(4)));
            st.put("d", Integer.parseInt(td.get(5)));
            st.put("pct", td.get(6));
            st.put("gb", td.get(7));
            st.put("streak", td.get(9));
            st.put("date", d.group(1) + "-" + d.group(2) + "-" + d.group(3));
            return st;
        }
        return null;
    }

    static String http(String address, String postBody) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        c.setUseCaches(false);
        try {
            if (postBody != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(postBody.getBytes(StandardCharsets.UTF_8));
                }
            }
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

    static List<JSONObject> fetchMonth(int season, int month) throws Exception {
        String body = "leId=1&srIdList=0%2C9%2C6&seasonId=" + season + "&gameMonth=" + String.format("%02d", month) + "&teamId=" + CODE;
        String text = http(SCHEDULE, body).trim();
        if (!text.startsWith("{")) throw new Exception("KBO가 데이터 대신 다른 페이지를 보냄");
        return parseMonth(new JSONObject(text), season);
    }

    /**
     * base(이전에 저장한 data/games.json 형식)에 KBO 최신 일정·결과·순위를 합칩니다.
     * all=true 면 시즌 전체 달을, 아니면 지난달과 이번 달만 받아옵니다. 하나라도 받으면 새 JSON, 아니면 null.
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
                if (today.getYear() != season) return null; // 시즌 밖에는 받을 게 없음
                int cur = today.getMonthValue();
                if (cur - 1 >= 3) months.add(cur - 1);
                if (cur >= 3 && cur <= 11) months.add(cur);
                if (months.isEmpty()) return null;
            }

            List<JSONObject> fresh = new ArrayList<>();
            List<Integer> got = new ArrayList<>();
            for (int m : months) {
                try {
                    fresh.addAll(fetchMonth(season, m));
                    got.add(m);
                } catch (Exception ignored) {
                }
            }
            if (got.isEmpty()) return null;

            // 받은 달은 새 데이터로, 나머지 달은 그대로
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
            data.put("games", arr);
            data.put("updated", java.time.Instant.now().toString());
            if (anyResult) {
                try {
                    JSONObject st = parseStanding(http(RANK, null), season);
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
