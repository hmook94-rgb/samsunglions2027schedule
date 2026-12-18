package kr.samsung2027.schedule;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 경기 1시간 전 알람: 라인업·시작 시간·취소를 확인합니다. */
public class LineupReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        final String date = intent.getStringExtra(Lineup.EXTRA_DATE), time = intent.getStringExtra(Lineup.EXTRA_TIME);
        new Thread(() -> {
            try {
                if (date != null && time != null) Lineup.check(app, date, time);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
