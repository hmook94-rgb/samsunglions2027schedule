package kr.samsung2027.schedule;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 위젯에 보일 내용: 다음 경기, 지난 경기, 시즌 전적. 안드로이드 없이도 돌아가는 순수 자바입니다. */
public final class Summary {
    private static final String[] DOW = {"월", "화", "수", "목", "금", "토", "일"};
    private static final Map<String, String> PARK = new HashMap<>();
    static {
        PARK.put("잠실", "잠실야구장");
        PARK.put("대구", "라이온즈 파크");
        PARK.put("문학", "랜더스필드");
        PARK.put("광주", "챔피언스필드");
        PARK.put("수원", "KT 위즈파크");
        PARK.put("사직", "사직야구장");
        PARK.put("창원", "NC파크");
        PARK.put("대전", "한화생명 볼파크");
        PARK.put("고척", "고척스카이돔");
        PARK.put("포항", "포항야구장");
        PARK.put("울산", "문수야구장");
        PARK.put("청주", "청주야구장");
    }

    public final Game next;
    public final Game last;
    public final int wins, losses, draws;
    public final LocalDate today;
    public final boolean seasonStarted;
    public final int rank; // 0 = 순위 없음
    private final List<Game> games;

    private Summary(List<Game> games, Game next, Game last, int wins, int losses, int draws, LocalDate today, boolean started, int rank) {
        this.games = games;
        this.next = next;
        this.last = last;
        this.wins = wins;
        this.losses = losses;
        this.draws = draws;
        this.today = today;
        this.seasonStarted = started;
        this.rank = rank;
    }

    /** games 는 날짜와 시간 순서대로 정렬되어 있어야 합니다. */
    public static Summary of(List<Game> games, LocalDate today) {
        return of(games, today, 0);
    }

    /** rank: KBO 팀 순위, 모르면 0. */
    public static Summary of(List<Game> games, LocalDate today, int rank) {
        Game next = null, last = null;
        int w = 0, l = 0, d = 0;
        for (Game g : games) {
            if (g.hasResult) {
                last = g;
                if ("승".equals(g.w)) w++;
                else if ("패".equals(g.w)) l++;
                else d++;
            } else if (next == null && g.note.isEmpty() && !g.date.isBefore(today)) {
                next = g;
            }
        }
        return new Summary(games, next, last, w, l, d, today, last != null, last != null ? rank : 0);
    }

    public static String parkName(String p) {
        String full = PARK.get(p);
        return full != null ? full : p;
    }

    public static String md(LocalDate d) {
        return d.getMonthValue() + "." + d.getDayOfMonth() + "(" + DOW[d.getDayOfWeek().getValue() - 1] + ")";
    }

    /** 다음 경기 뒤로 이어지는 경기 n개 (취소·결과 난 경기 제외). */
    public List<Game> upcoming(int n) {
        List<Game> out = new java.util.ArrayList<>();
        boolean after = false;
        for (Game g : games) {
            if (g == next) { after = true; continue; }
            if (after && !g.hasResult && g.note.isEmpty()) out.add(g);
            if (out.size() >= n) break;
        }
        return out;
    }

    /** "3.21(일) vs NC · 홈" */
    public static String rowText(Game g) {
        return md(g.date) + " vs " + g.op + " · " + (g.home ? "홈" : "원정");
    }

    public String heroText() {
        return next == null ? "시즌 종료" : "vs " + next.op;
    }

    public String tagText() {
        return next == null ? "" : (next.home ? "홈" : "원정");
    }

    public String dateText() {
        if (next == null) return "";
        long days = ChronoUnit.DAYS.between(today, next.date);
        String when = days == 0 ? "오늘" : days == 1 ? "내일" : md(next.date);
        return when + " " + next.time;
    }

    public String parkText() {
        return next == null ? "" : parkName(next.park);
    }

    public String recordText() {
        return (rank > 0 ? rank + "위 · " : "") + wins + "승 " + losses + "패" + (draws > 0 ? " " + draws + "무" : "");
    }

    /** 한 줄 위젯용 짧은 문구: "3위 · 12승 8패" 또는 "개막 D-92" */
    public String shortFoot() {
        if (!seasonStarted) return footText();
        return (rank > 0 ? rank + "위 · " : "") + wins + "승 " + losses + "패";
    }

    public String footText() {
        if (!seasonStarted) {
            if (next == null) return "";
            long days = ChronoUnit.DAYS.between(today, next.date);
            return days > 0 ? "개막 D-" + days : "오늘 개막";
        }
        String s = recordText();
        if (last != null) s += " · 지난 경기 " + last.my + ":" + last.opScore + " " + last.w;
        return s;
    }
}
