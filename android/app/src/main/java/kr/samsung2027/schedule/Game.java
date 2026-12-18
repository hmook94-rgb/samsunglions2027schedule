package kr.samsung2027.schedule;

import java.time.LocalDate;

/** 경기 하나. data/games.json 의 한 줄과 같습니다. */
public final class Game {
    public final LocalDate date;
    public final String time;
    public final boolean home;
    public final String op;
    public final String park;
    public final boolean hasResult;
    public final int my;
    public final int opScore;
    public final String w;
    public final String note;

    public Game(LocalDate date, String time, boolean home, String op, String park,
                boolean hasResult, int my, int opScore, String w, String note) {
        this.date = date;
        this.time = time == null ? "" : time;
        this.home = home;
        this.op = op == null ? "" : op;
        this.park = park == null ? "" : park;
        this.hasResult = hasResult;
        this.my = my;
        this.opScore = opScore;
        this.w = w == null ? "" : w;
        this.note = note == null ? "" : note;
    }
}
