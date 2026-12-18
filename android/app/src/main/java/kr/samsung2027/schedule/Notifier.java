package kr.samsung2027.schedule;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;

/** 휴대폰 알림: 라인업 발표, 경기 시간 변경·취소. 같은 내용은 한 번만 보냅니다. */
public final class Notifier {
    static final String CH_LINEUP = "lineup", CH_CHANGE = "change";
    private static final String PREFS = "notified";

    private Notifier() {
    }

    static void ensureChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel a = new NotificationChannel(CH_LINEUP, "라인업 알림", NotificationManager.IMPORTANCE_DEFAULT);
        a.setDescription("경기 1시간 전쯤 삼성 선발 라인업이 발표되면 알려줍니다.");
        NotificationChannel b = new NotificationChannel(CH_CHANGE, "경기 시간 변경·취소 알림", NotificationManager.IMPORTANCE_HIGH);
        b.setDescription("경기 시작 시간이 바뀌거나 경기가 취소되면 알려줍니다.");
        nm.createNotificationChannel(a);
        nm.createNotificationChannel(b);
    }

    /** 이미 보낸 알림이면 false. key 는 내용이 같으면 같은 값. */
    static boolean firstTime(Context c, String key) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean(key, false)) return false;
        p.edit().putBoolean(key, true).apply();
        return true;
    }

    static boolean alreadySent(Context c, String key) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(key, false);
    }

    /** date: 알림을 눌렀을 때 앱에서 열 경기 날짜 (yyyy-MM-dd). */
    static void show(Context c, String channel, int id, String title, String text, String date) {
        ensureChannels(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        Intent open = new Intent(c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_DATE, date);
        PendingIntent pi = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String first = text.contains("\n") ? text.substring(0, text.indexOf('\n')) : text;
        Notification n = new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_stat_sl)                 // 상단 상태표시줄: SL 실루엣 (안드로이드는 흰색 한 가지로만 표시)
                .setLargeIcon(BitmapFactory.decodeResource(c.getResources(), R.drawable.emblem_away))   // 알림 안: 컬러 SL 엠블럼
                .setColor(0xFF074CA1)
                .setContentTitle(title)
                .setContentText(first)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(id, n);
        } catch (SecurityException ignored) {
            // 알림 권한이 꺼져 있음
        }
    }
}
