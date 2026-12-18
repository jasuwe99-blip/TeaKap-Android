package com.teakap.orders;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import org.json.JSONObject;
import java.io.File;

public final class OrderAlarmService extends Service {
    static final String CHANNEL="teakap_order_monitor_v1";
    static final int NOTIFICATION=214, AUTH_NOTICE=215, ORDER_NOTICE=216;
    static final String ORDER_CHANNEL="teakap_new_order_v2";
    static volatile long lastSuccessfulPoll=0L;
    static volatile boolean monitoring=false;
    static final String AUTH_CHANNEL="teakap_device_alerts_v1";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private ChatSupport.Monitor chatMonitor;
    private MediaPlayer player;
    private ToneGenerator tone;
    private PowerManager.WakeLock wake;
    private boolean running,busy,known,online;
    private int pending=-1,oldVolume=-1;
    private long soundStamp=-1,nextBuzz=0;
    private boolean customFailed=false, orderNoticeShown=false;
    private String token="",lastNotice="";
    private final Runnable poll=new Runnable(){public void run(){
        if(!running)return;
        refresh();
        handler.postDelayed(this,10000);
    }};
    private final Runnable pulse=new Runnable(){public void run(){
        if(!running)return;
        try{updateAlarm();}catch(RuntimeException e){releaseAudio();}
        handler.postDelayed(this,1000);
    }};
    @Override public void onCreate(){
        super.onCreate();
        prefs=getSharedPreferences("teakap_demo",MODE_PRIVATE);
        chatMonitor=new ChatSupport.Monitor(this);
        if(Build.VERSION.SDK_INT>=26){
            NotificationChannel channel=new NotificationChannel(CHANNEL,"Tea Kap order monitoring",NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null,null);channel.enableVibration(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
            NotificationChannel auth=new NotificationChannel(AUTH_CHANNEL,"Tea Kap connection alerts",NotificationManager.IMPORTANCE_DEFAULT);
            auth.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            getSystemService(NotificationManager.class).createNotificationChannel(auth);
            NotificationChannel order=new NotificationChannel(ORDER_CHANNEL,"New Tea Kap orders",NotificationManager.IMPORTANCE_HIGH);
            // The service plays the user-selected alarm and controls its volume/silent mode.
            order.setSound(null,null);order.enableVibration(false);
            order.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            getSystemService(NotificationManager.class).createNotificationChannel(order);
        }
    }
    private Notification notice(String message){
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Tea Kap orders")
            .setContentText(message).setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_SERVICE).build();
    }
    private void updateNotice(){
        String s=!online?(known?"Connection interrupted — retrying":"Connecting to order system"):
            pending>0?pending+" new order"+(pending==1?"":"s")+" — open Tea Kap to accept":"Monitoring for new orders";
        if(!lastNotice.equals(s)){
            lastNotice=s;getSystemService(NotificationManager.class).notify(NOTIFICATION,notice(s));
        }
    }
    private void updateOrderNotice(){
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(pending<=0){nm.cancel(ORDER_NOTICE);orderNoticeShown=false;return;}
        if(orderNoticeShown)return;
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi=PendingIntent.getActivity(this,2,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,ORDER_CHANNEL):new Notification.Builder(this);
        nm.notify(ORDER_NOTICE,b.setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("New Tea Kap order")
            .setContentText("Open Tea Kap to accept your pending orders.")
            .setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_EVENT)
            .setPriority(Notification.PRIORITY_HIGH).build());
        orderNoticeShown=true;
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        startForeground(NOTIFICATION,notice("Connecting to order system"));
        lastNotice="";
        monitoring=true;
        String stored=DeviceSession.load(this).optString("token");
        if(stored.isEmpty()){stopSelf();return START_NOT_STICKY;}
        chatMonitor.start(stored);
        getSystemService(NotificationManager.class).cancel(AUTH_NOTICE);
        if(!stored.equals(token)){
            token=stored;pending=-1;known=false;online=false;lastSuccessfulPoll=0L;updateOrderNotice();releaseAudio();
        }
        if(!running){
            running=true;
            PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
            if(pm!=null){wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TeaKap:OrderMonitor");wake.setReferenceCounted(false);wake.acquire();}
            handler.post(poll);handler.post(pulse);
        }else{handler.removeCallbacks(poll);handler.post(poll);}
        updateNotice();
        return START_STICKY;
    }
    private void refresh(){
        if(!running||busy)return;
        busy=true;final String activeToken=token;
        new Thread(()->{
            int count=-1;boolean invalid=false;
            try{
                JSONObject result=MainActivity.cloudCall(DeviceSession.PUBLIC_KEY,new JSONObject().put("action","android_pending").put("token",activeToken));
                count=result.getJSONObject("data").getInt("count");
                if(count<0)throw new IllegalStateException("Invalid pending count");
            }catch(Exception e){
                try{
                    JSONObject role=MainActivity.cloudCall(DeviceSession.PUBLIC_KEY,new JSONObject().put("action","get_role").put("token",activeToken));
                    String name=role.optString("data","");
                    invalid=role.has("data")&&!name.equals("owner")&&!name.equals("staff");
                }catch(Exception ignored){}
            }
            final int resultCount=count;final boolean expired=invalid;
            handler.post(()->{
                busy=false;
                if(!running||!activeToken.equals(token))return;
                if(expired){
                    DeviceSession.clearIfMatches(this,activeToken);
                    releaseAudio();
                    try {
                        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        PendingIntent pi=PendingIntent.getActivity(this,1,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,AUTH_CHANNEL):new Notification.Builder(this);
                        getSystemService(NotificationManager.class).notify(AUTH_NOTICE,b.setSmallIcon(android.R.drawable.ic_dialog_alert)
                            .setContentTitle("Tea Kap monitoring paused")
                            .setContentText("Open Tea Kap to renew device authorization.")
                            .setContentIntent(pi).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build());
                    }catch(RuntimeException ignored){}
                    stopSelf();return;
                }
                online=resultCount>=0;
                if(online){pending=resultCount;known=true;lastSuccessfulPoll=SystemClock.elapsedRealtime();}
                updateNotice();updateOrderNotice();updateAlarm();
            });
        },"TeaKap-order-monitor").start();
    }
    private void updateAlarm(){
        if(pending<=0){releaseAudio();return;}
        int volume=Math.max(0,Math.min(100,prefs.getInt("volume",80)));
        boolean silent=prefs.getBoolean("silent",false);
        if(prefs.getBoolean("vibrate",true)&&SystemClock.elapsedRealtime()>=nextBuzz){
            nextBuzz=SystemClock.elapsedRealtime()+1800;
            try{Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);if(v!=null&&v.hasVibrator())v.vibrate(250);}catch(Exception ignored){}
        }
        if(silent||volume==0){releaseAudio();return;}
        File sound=new File(getFilesDir(),"order_alarm.mp3");
        long stamp=sound.isFile()?sound.lastModified()+sound.length():-1;
        if(stamp!=soundStamp){releaseAudio();customFailed=false;soundStamp=stamp;}
        if(!customFailed){
            try{
                if(player==null){
                    releaseAudio();player=new MediaPlayer();
                    player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                    if(sound.isFile())player.setDataSource(sound.getAbsolutePath());else player.setDataSource(this,RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));player.setLooping(true);
                    player.setOnErrorListener((m,w,x)->{customFailed=true;releaseAudio();return true;});
                    player.prepare();player.start();
                }
                player.setVolume(volume/100f,volume/100f);
                if(!player.isPlaying())player.start();
                return;
            }catch(Exception e){customFailed=true;releaseAudio();}
        }
        try{
            if(tone==null||oldVolume!=volume){releaseAudio();tone=new ToneGenerator(AudioManager.STREAM_ALARM,volume);oldVolume=volume;}
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,650);
        }catch(RuntimeException e){releaseAudio();}
    }
    private void releaseAudio(){
        if(player!=null){try{player.release();}catch(Exception ignored){}player=null;}
        if(tone!=null){try{tone.stopTone();tone.release();}catch(Exception ignored){}tone=null;}
    }
    @Override public void onDestroy(){
        if(chatMonitor!=null)chatMonitor.stop();
        running=false;monitoring=false;lastSuccessfulPoll=0L;handler.removeCallbacksAndMessages(null);releaseAudio();
        getSystemService(NotificationManager.class).cancel(ORDER_NOTICE);
        if(wake!=null&&wake.isHeld())wake.release();
        stopForeground(true);super.onDestroy();
    }
    @Override public IBinder onBind(Intent i){return null;}
}
