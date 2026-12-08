package com.teakap.orders;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    final int GREEN=0xff008f55, INK=0xff17251e, GRAY=0xff65716b, WHITE=0xffffffff;
    final String[] states={"New","Preparing","Ready","Completed"};
    final ArrayList<Order> orders=new ArrayList<>();
    final Handler handler=new Handler(Looper.getMainLooper());
    LinearLayout root, content; android.content.SharedPreferences prefs;
    String screen="Orders"; int tab=0, next=1, volume=80; boolean silent=false,vibrate=true,testing=false;
    ToneGenerator tone; MediaPlayer customPlayer; String printer=""; long testUntil=0;
    static final int PICK_ALARM_MP3=42;
    static final long MAX_ALARM_BYTES=20L*1024*1024;
    boolean customSoundFailed=false, importingSound=false;
    // Live preview uses the same authenticated API as the owner website.
    // Do not persist owner PINs or put a service-role key into the APK.
    static final String CLOUD_URL="https://jfmxqokkzyrthtpxgakl.supabase.co/functions/v1/teakap-api";
    boolean liveMode=false, cloudBusy=false, cloudFresh=false;
    String cloudToken="", cloudKey="", cloudMessage="Not connected";
    JSONArray liveOrders=new JSONArray();
    int cloudEpoch=0;
    final Runnable cloudPoll=new Runnable(){public void run(){
        if(liveMode&&!cloudToken.isEmpty()&&!cloudBusy)refreshCloud();
        handler.postDelayed(this,5000);
    }};
    boolean isPublicKey(String key){
        if(key.startsWith("sb_publishable_"))return true;
        try{
            String[] parts=key.split("\\.");
            if(parts.length!=3)return false;
            JSONObject payload=new JSONObject(new String(android.util.Base64.decode(parts[1],android.util.Base64.URL_SAFE|android.util.Base64.NO_WRAP|android.util.Base64.NO_PADDING),StandardCharsets.UTF_8));
            return "anon".equals(payload.optString("role"))&&"jfmxqokkzyrthtpxgakl".equals(payload.optString("ref"));
        }catch(Exception ignored){return false;}
    }
    JSONObject cloudCall(String key,JSONObject request)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(CLOUD_URL).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(12000);c.setReadTimeout(12000);
            c.setRequestMethod("POST");c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json");
            c.setRequestProperty("apikey",key);
            c.setRequestProperty("Authorization","Bearer "+key);
            try(OutputStream out=c.getOutputStream()){out.write(request.toString().getBytes(StandardCharsets.UTF_8));}
            int status=c.getResponseCode();
            if(status<200||status>=300)throw new IOException("Website API returned HTTP "+status);
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){byte[] bytes=new byte[8192];int n;while((n=in.read(bytes))!=-1){if(buffer.size()+n>8*1024*1024)throw new IOException("Response too large");buffer.write(bytes,0,n);}}
            JSONObject result=new JSONObject(new String(buffer.toByteArray(),StandardCharsets.UTF_8));
            if(!result.optBoolean("success",false)||result.has("error"))throw new IOException("Website rejected the request");
            return result;
        }finally{c.disconnect();}
    }
    void connectWebsite(){
        if(cloudBusy){toast("A website request is in progress.");return;}
        LinearLayout form=vertical();form.setPadding(dp(20),dp(8),dp(20),dp(8));
        EditText key=new EditText(this);key.setHint("Supabase public anon key");key.setText(cloudKey);key.setSingleLine(true);
        EditText user=new EditText(this);user.setHint("Owner or staff username");user.setSingleLine(true);
        EditText pin=new EditText(this);pin.setHint("PIN");pin.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        label(form,"Connect privately using your existing website account. PIN is not saved.",14,GRAY,false);
        add(form,key);add(form,user);add(form,pin);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Connect to Tea Kap website").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Connect",null).create();
        d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{
            final String k=key.getText().toString().trim(),u=user.getText().toString().trim(),p=pin.getText().toString();
            if(!isPublicKey(k)){key.setError("Use the public anon key from your Tea Kap project, never a service-role or secret key.");return;}
            if(u.isEmpty()||p.isEmpty()){toast("Enter your website username and PIN.");return;}
            pin.setText("");d.dismiss();cloudBusy=true;
            final int epoch=++cloudEpoch;
            new Thread(()->{
                try{
                    JSONObject result=cloudCall(k,new JSONObject().put("action","login").put("username",u).put("pin",p));
                    String role=result.optString("role"),token=result.optString("token",result.optString("session_token"));
                    if(!("owner".equals(role)||"staff".equals(role))||token.trim().isEmpty())throw new IOException("Authorized session missing");
                    JSONArray rows=cloudCall(k,new JSONObject().put("action","get_orders").put("token",token)).getJSONArray("data");
                    validateOrders(rows);
                    runOnUiThread(()->{
                        if(isDestroyed()||epoch!=cloudEpoch)return;
                        cloudBusy=false;cloudToken=token;cloudKey=k;liveMode=true;cloudFresh=true;liveOrders=rows;orders.clear();testUntil=0;stopTone();
                        prefs.edit().putBoolean("live_mode",true).putString("cloud_anon_key",k).apply();
                        cloudMessage="Connected • read-only order preview";screen="Orders";tab=0;render();toast("Website connection verified.");
                    });
                }catch(Exception e){runOnUiThread(()->{if(isDestroyed()||epoch!=cloudEpoch)return;cloudBusy=false;toast("Connection failed. Check your public key, account and internet.");});}
            }).start();
        }));d.show();
    }
    void validateOrders(JSONArray rows)throws JSONException{
        for(int i=0;i<rows.length();i++){
            JSONObject o=rows.getJSONObject(i);
            if(first(o,"id","order_id").isEmpty()||first(o,"status","order_status").isEmpty())throw new JSONException("Unexpected order data");
        }
    }
    String first(JSONObject o,String... keys){
        for(String k:keys)if(o.has(k)&&!o.isNull(k)){String v=o.optString(k,"");if(!v.isEmpty())return v;}
        return "";
    }
    String display(JSONObject o,String... keys){String v=first(o,keys);return v.isEmpty()?"Not provided":v;}
    String peso(JSONObject o,String... keys){
        try{return "₱"+new BigDecimal(first(o,keys)).setScale(2,java.math.RoundingMode.HALF_UP).toPlainString();}
        catch(Exception e){return "Not provided";}
    }
    String liveStatus(JSONObject o){return first(o,"status","order_status").toLowerCase(Locale.ROOT);}
    int liveTab(JSONObject o){
        String status=liveStatus(o);
        if(status.equals("pending")||status.equals("new"))return 0;
        if(status.equals("accepted")||status.equals("preparing"))return 1;
        if(status.equals("ready")||status.equals("out_for_delivery"))return 2;
        if(status.equals("completed")||status.equals("delivered"))return 3;
        return -1;
    }
    boolean hasLivePending(){
        if(!liveMode||cloudToken.isEmpty())return false;
        for(int i=0;i<liveOrders.length();i++){JSONObject o=liveOrders.optJSONObject(i);if(o!=null&&liveTab(o)==0)return true;}
        return false;
    }
    void refreshCloud(){
        final int epoch=cloudEpoch;final String k=cloudKey,t=cloudToken;cloudBusy=true;
        new Thread(()->{
            try{
                JSONArray rows=cloudCall(k,new JSONObject().put("action","get_orders").put("token",t)).getJSONArray("data");validateOrders(rows);
                runOnUiThread(()->{
                    if(isDestroyed()||epoch!=cloudEpoch)return;
                    boolean changed=!rows.toString().equals(liveOrders.toString())||!cloudFresh;
                    liveOrders=rows;cloudBusy=false;cloudFresh=true;cloudMessage="Connected • read-only order preview";
                    if(changed&&(screen.equals("Orders")||screen.equals("History")))render();
                });
            }catch(Exception e){runOnUiThread(()->{
                if(isDestroyed()||epoch!=cloudEpoch)return;
                boolean wasFresh=cloudFresh;cloudBusy=false;cloudFresh=false;cloudMessage="Sync failed • reconnect in Settings";
                if(wasFresh&&(screen.equals("Orders")||screen.equals("History")))render();
            });}
        }).start();
    }
    void disconnectWebsite(){
        cloudEpoch++;cloudToken="";cloudBusy=false;cloudFresh=false;liveOrders=new JSONArray();cloudMessage="Not connected";testUntil=0;stopTone();render();
    }
    void showLiveOrders(boolean history){
        if(cloudToken.isEmpty()){label(content,"Website is not connected",18,INK,true);gap(content,8);btn(content,"Connect website",()->connectWebsite(),true);return;}
        label(content,cloudFresh?"Live order preview":"Last received orders • sync failed",14,GRAY,true);
        gap(content,12);boolean found=false;
        for(int i=0;i<liveOrders.length();i++){
            JSONObject o=liveOrders.optJSONObject(i);if(o==null)continue;
            int n=liveTab(o);
            if(history?n!=3:(n!=tab&&!(n<0&&tab==0)))continue;
            found=true;
            LinearLayout card=vertical();card.setPadding(dp(16),dp(16),dp(16),dp(12));card.setBackground(bg(0xfff2f6f3,14));
            label(card,display(o,"order_number","id","order_id")+"  •  "+display(o,"status","order_status"),18,GREEN,true);
            gap(card,8);label(card,display(o,"customer_name")+" · "+peso(o,"total","total_amount"),16,INK,true);
            label(card,display(o,"payment_method")+" · "+display(o,"payment_status"),14,GRAY,false);
            btn(card,"View Order",()->liveDetails(o),false);add(content,card);gap(content,12);
        }
        if(!found)label(content,"No orders in this section",16,GRAY,false);
    }
    void liveDetails(JSONObject o){
        LinearLayout body=vertical();body.setPadding(dp(20),dp(12),dp(20),dp(12));
        label(body,"Customer: "+display(o,"customer_name")+"\nContact: "+display(o,"mobile_number","customer_phone")+"\nDelivery address: "+display(o,"delivery_address")+"\nPayment: "+display(o,"payment_method")+" · "+display(o,"payment_status"),15,INK,false);
        if(!first(o,"gps_latitude").isEmpty()&&!first(o,"gps_longitude").isEmpty())label(body,"GPS: "+first(o,"gps_latitude")+", "+first(o,"gps_longitude"),14,GRAY,false);
        gap(body,12);JSONArray items=o.optJSONArray("items");if(items==null)items=o.optJSONArray("order_items");
        if(items!=null){for(int i=0;i<items.length();i++){JSONObject item=items.optJSONObject(i);if(item!=null)label(body,display(item,"quantity","qty")+" × "+display(item,"product_name","name")+"  "+peso(item,"unit_price"),15,INK,false);}}
        else label(body,"Order items not included in API response.",14,GRAY,false);
        gap(body,12);label(body,"Subtotal: "+peso(o,"subtotal")+"\nDelivery fee: "+peso(o,"delivery_fee")+"\nTotal: "+peso(o,"total","total_amount"),17,INK,true);
        gap(body,8);label(body,"Read-only preview. Process this order on the owner website until live actions are verified.",14,GRAY,false);
        ScrollView sv=new ScrollView(this);sv.addView(body);new AlertDialog.Builder(this).setTitle(display(o,"order_number","id","order_id")).setView(sv).setNegativeButton("Close",null).show();
    }
    void liveSettings(){
        label(content,"Website connection",18,INK,true);label(content,cloudMessage,14,GRAY,false);gap(content,8);
        btn(content,cloudToken.isEmpty()?"Connect Website":"Reconnect Website",()->connectWebsite(),true);
        if(liveMode){btn(content,"Disconnect Website",()->disconnectWebsite(),false);
            btn(content,"Return to Offline Demo",()->{disconnectWebsite();liveMode=false;orders.clear();prefs.edit().putBoolean("live_mode",false).apply();render();},false);}
        label(content,"Private session is held in memory; reconnect after restarting. This preview reads live orders only.",12,GRAY,false);gap(content,18);
    }
    File alarmFile(){return new File(getFilesDir(),"order_alarm.mp3");}
    String alarmSoundName(){return alarmFile().isFile()?prefs.getString("alarm_sound_name","Custom MP3"):"Default alarm";}
    final Runnable alarm=new Runnable(){public void run(){
        boolean pending=hasLivePending(); if(!liveMode)for(Order o:orders) if(o.status==0) pending=true;
        if(pending||SystemClock.elapsedRealtime()<testUntil){
            if(!silent&&volume>0)playAlarmSound();else stopTone();
            if(vibrate){try{Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);if(v!=null&&v.hasVibrator())v.vibrate(250);}catch(Exception ignored){}}
        }else stopTone();
        handler.postDelayed(this,1250);
    }};
    static class Order { int id,status=0; long fee=0; boolean paid=false; final long created=System.currentTimeMillis(); final long subtotal=35000; long total(){return subtotal+fee;} }
    @Override public void onCreate(Bundle b){super.onCreate(b);prefs=getSharedPreferences("teakap_demo",MODE_PRIVATE);volume=prefs.getInt("volume",80);silent=prefs.getBoolean("silent",false);vibrate=prefs.getBoolean("vibrate",true);printer=prefs.getString("printer","");liveMode=prefs.getBoolean("live_mode",false);cloudKey=prefs.getString("cloud_anon_key","");getWindow().setStatusBarColor(WHITE);getWindow().setNavigationBarColor(WHITE);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);render();handler.post(alarm);handler.post(cloudPoll);}
    @Override public void onDestroy(){cloudEpoch++;cloudToken="";handler.removeCallbacksAndMessages(null);stopTone();super.onDestroy();}
    void playAlarmSound(){
        if(alarmFile().isFile()&&!customSoundFailed){
            try{
                if(customPlayer==null){
                    customPlayer=new MediaPlayer();
                    customPlayer.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                    customPlayer.setDataSource(alarmFile().getAbsolutePath());
                    customPlayer.setLooping(true);
                    customPlayer.setVolume(volume/100f,volume/100f);
                    customPlayer.setOnErrorListener((mp,what,extra)->{
                        customSoundFailed=true;stopTone();toast("Custom sound could not play. Using default alarm.");return true;
                    });
                    customPlayer.prepare();
                    customPlayer.start();
                }else if(!customPlayer.isPlaying())customPlayer.start();
                return;
            }catch(Exception e){
                customSoundFailed=true;stopTone();toast("Custom sound could not play. Using default alarm.");
            }
        }
        try{if(tone==null)tone=new ToneGenerator(AudioManager.STREAM_MUSIC,volume);tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,650);}catch(RuntimeException ignored){}
    }
    void stopTone(){
        if(customPlayer!=null){customPlayer.release();customPlayer=null;}
        if(tone!=null){tone.stopTone();tone.release();tone=null;}
    }
    void chooseAlarmMp3(){
        if(importingSound){toast("Sound import is already in progress.");return;}
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.setType("audio/*");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivityForResult(picker,PICK_ALARM_MP3);}catch(ActivityNotFoundException e){toast("No audio file picker available.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK_ALARM_MP3&&result==RESULT_OK&&data!=null&&data.getData()!=null)importAlarmMp3(data.getData());
    }
    void importAlarmMp3(android.net.Uri uri){
        if(importingSound)return;
        importingSound=true;toast("Importing MP3...");
        new Thread(()->{
            File temp=null;
            try{
                String name="Custom MP3";
                try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))name=cursor.getString(0);
                }
                String mime=getContentResolver().getType(uri);
                if(!name.toLowerCase(Locale.ROOT).endsWith(".mp3")&&!"audio/mpeg".equalsIgnoreCase(mime)&&!"audio/mp3".equalsIgnoreCase(mime)&&!"audio/x-mp3".equalsIgnoreCase(mime))throw new IOException("Please choose an MP3 file.");
                temp=File.createTempFile("alarm_import_",".tmp",getFilesDir());
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                    if(in==null)throw new IOException("Unable to open the selected file.");
                    byte[] buffer=new byte[8192];long size=0;int n;
                    while((n=in.read(buffer))!=-1){size+=n;if(size>MAX_ALARM_BYTES)throw new IOException("MP3 must be 20 MB or smaller.");out.write(buffer,0,n);}
                    if(size==0)throw new IOException("The selected file is empty.");
                }
                MediaPlayer check=new MediaPlayer();
                try{check.setDataSource(temp.getAbsolutePath());check.prepare();if(check.getDuration()<=0)throw new IOException("Invalid audio file.");}finally{check.release();}
                final File ready=temp;final String selectedName=name;
                runOnUiThread(()->{
                    importingSound=false;
                    if(isFinishing()||isDestroyed()){ready.delete();return;}
                    try{
                        stopTone();
                        android.system.Os.rename(ready.getAbsolutePath(),alarmFile().getAbsolutePath());
                        customSoundFailed=false;
                        prefs.edit().putString("alarm_sound_name",selectedName).apply();
                        if(screen.equals("Settings"))render();
                        toast("MP3 saved as your order alarm.");
                    }catch(Exception e){toast("Could not save MP3. Previous alarm kept.");}
                    finally{ready.delete();}
                });
            }catch(Exception e){
                if(temp!=null)temp.delete();
                final String message=e.getMessage();
                runOnUiThread(()->{importingSound=false;if(!isDestroyed())toast("MP3 import failed"+(message==null?".":": "+message));});
            }
        }).start();
    }
    void restoreDefaultAlarm(){
        if(importingSound){toast("Finish importing the MP3 first.");return;}
        if(alarmFile().exists()&&!alarmFile().delete()){toast("Could not remove custom sound.");return;}
        stopTone();customSoundFailed=false;
        prefs.edit().remove("alarm_sound_name").apply();
        render();toast("Default alarm restored.");
    }
    void changeAlarmVolume(int value){
        if(customPlayer!=null){
            if(value<=0)stopTone();
            else try{customPlayer.setVolume(value/100f,value/100f);}catch(RuntimeException e){stopTone();}
        }else if(tone!=null){stopTone();}
    }
    void stopIfNoPending(){for(Order o:orders)if(o.status==0)return;if(SystemClock.elapsedRealtime()>=testUntil)stopTone();}
    int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    String money(long cents){return "₱"+String.format(Locale.US,"%,.2f",cents/100.0);}
    String code(Order o){return String.format(Locale.US,"DEMO-%04d",o.id);}
    TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(null,Typeface.BOLD);return t;}
    LinearLayout vertical(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    void gap(LinearLayout l,int n){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    void label(LinearLayout l,String s,int size,int color,boolean bold){add(l,text(s,size,color,bold));}
    Button button(String s,Runnable action,boolean primary){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextSize(15);b.setTextColor(primary?WHITE:GREEN);b.setBackground(bg(primary?GREEN:0xffeaf5ef,12));b.setPadding(dp(12),dp(12),dp(12),dp(12));b.setOnClickListener(v->action.run());return b;}
    void btn(LinearLayout l,String s,Runnable action,boolean primary){add(l,button(s,action,primary));gap(l,8);}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    void render(){
        root=vertical();root.setBackgroundColor(WHITE);setContentView(root);
        LinearLayout head=row();head.setPadding(dp(16),dp(12),dp(16),dp(8));ImageView logo=new ImageView(this);logo.setImageResource(com.teakap.orders.R.drawable.teakap_leaf);head.addView(logo,new LinearLayout.LayoutParams(dp(44),dp(44)));TextView title=text("Tea Kap",25,INK,true);head.addView(title,new LinearLayout.LayoutParams(0,-2,1));head.addView(text(liveMode?(cloudFresh?"LIVE":"OFFLINE"):"DEMO • Offline",12,GRAY,true));add(root,head);
        TextView demo=text(liveMode?cloudMessage:"Sample orders only — not connected to live orders",12,GRAY,false);demo.setPadding(dp(16),0,dp(16),dp(8));add(root,demo);
        if(screen.equals("Orders")){LinearLayout tabs=row();for(int i=0;i<states.length;i++){final int n=i;LinearLayout item=vertical();FrameLayout tabLabel=new FrameLayout(this);TextView t=text(states[i],13,tab==i?GREEN:GRAY,true);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(17),0,dp(10));tabLabel.addView(t,new FrameLayout.LayoutParams(-1,-2));int count=0;if(liveMode){for(int j=0;j<liveOrders.length();j++){JSONObject o=liveOrders.optJSONObject(j);if(o!=null&&liveTab(o)==i)count++;}}else for(Order o:orders)if(o.status==i)count++;if(i<2&&count>0){TextView number=text(count>99?"99+":String.valueOf(count),10,WHITE,true);number.setGravity(Gravity.CENTER);number.setIncludeFontPadding(false);number.setBackground(bg(0xffe53935,12));number.setMinWidth(dp(19));number.setPadding(dp(4),0,dp(4),0);FrameLayout.LayoutParams badgeParams=new FrameLayout.LayoutParams(-2,dp(19),Gravity.TOP|Gravity.RIGHT);badgeParams.topMargin=dp(1);badgeParams.rightMargin=dp(3);tabLabel.addView(number,badgeParams);tabLabel.setContentDescription(states[i]+", "+count+" orders");}add(item,tabLabel);View line=new View(this);line.setBackgroundColor(tab==i?GREEN:0xffe7ebe8);item.addView(line,new LinearLayout.LayoutParams(-1,dp(3)));item.setOnClickListener(v->{tab=n;render();});tabs.addView(item,new LinearLayout.LayoutParams(0,-2,1));}add(root,tabs);}
        ScrollView scroll=new ScrollView(this);content=vertical();content.setPadding(dp(16),dp(18),dp(16),dp(16));scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(screen.equals("Orders"))showOrders();else if(screen.equals("Sales"))showSales();else if(screen.equals("History"))showHistory();else showSettings();
        LinearLayout nav=row();nav.setPadding(dp(4),dp(4),dp(4),dp(8));for(String name:new String[]{"Orders","Sales","History","Settings"}){TextView t=text(name.equals("Settings")?"⚙\nSettings":name.equals("Orders")?"▤\nOrders":name.equals("Sales")?"▥\nSales":"◷\nHistory",14,screen.equals(name)?GREEN:GRAY,true);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(10),0,dp(10));t.setOnClickListener(v->{screen=name;render();});nav.addView(t,new LinearLayout.LayoutParams(0,-2,1));}add(root,nav);
    }
    void showOrders(){if(liveMode){showLiveOrders(false);return;}boolean found=false;for(Order o:orders)if(o.status==tab){found=true;orderCard(o);}if(!found){gap(content,72);TextView empty=text(tab==0?"No New Orders for Now":"No "+states[tab]+" Orders",18,GRAY,true);empty.setGravity(Gravity.CENTER);add(content,empty);gap(content,8);TextView hint=text("Waiting for customer orders",14,GRAY,false);hint.setGravity(Gravity.CENTER);add(content,hint);}}
    void orderCard(Order o){LinearLayout card=vertical();card.setPadding(dp(16),dp(16),dp(16),dp(12));card.setBackground(bg(0xfff2f6f3,14));label(card,code(o)+"  •  "+states[o.status],18,GREEN,true);gap(card,8);label(card,"Sample Customer · "+money(o.total()),16,INK,true);label(card,"Cash on Delivery · "+(o.paid?"Paid":"Unpaid"),14,GRAY,false);gap(card,10);btn(card,"View Order",()->details(o),false);if(o.status==0)btn(card,"Accept Order",()->{o.status=1;stopIfNoPending();tab=1;render();details(o);},true);add(content,card);gap(content,12);}
    void details(Order o){
        LinearLayout body=vertical();body.setPadding(dp(20),dp(12),dp(20),dp(12));label(body,"Customer: Sample Customer\nContact: 09XX XXX XXXX\nDelivery address: Sample address, Mabalacat\nPayment: Cash on Delivery · "+(o.paid?"Paid":"Unpaid"),15,INK,false);gap(body,12);label(body,"1 × Strawberry & Cream     ₱90.00\n1 × B1G1 Milktea + CC       ₱150.00\n1 × Siomai                           ₱50.00\n1 × French Fries                 ₱60.00",15,INK,false);gap(body,12);label(body,"Subtotal: "+money(o.subtotal)+"\nDelivery fee: "+money(o.fee)+"\nTotal: "+money(o.total()),17,INK,true);gap(body,10);
        ScrollView sv=new ScrollView(this);sv.addView(body);AlertDialog d=new AlertDialog.Builder(this).setTitle(code(o)+" · "+states[o.status]).setView(sv).setNegativeButton("Close",null).create();
        if(o.status==0)btn(body,"Accept Order",()->{o.status=1;stopIfNoPending();tab=1;d.dismiss();render();details(o);},true);
        if(o.status>0){btn(body,o.fee==0?"Add Delivery Fee":"Edit Delivery Fee",()->{d.dismiss();editFee(o);},false);btn(body,"Receipt Preview / Print",()->receipt(o),false);}
        if(o.status>0&&o.status<3&&!o.paid)btn(body,"Confirm Cash Received",()->new AlertDialog.Builder(this).setMessage("Confirm payment of "+money(o.total())+"?").setNegativeButton("Cancel",null).setPositiveButton("Confirm",(a,b)->{o.paid=true;d.dismiss();render();details(o);}).show(),false);
        if(o.status==1)btn(body,"Mark Ready",()->{o.status=2;tab=2;d.dismiss();render();},true);
        if(o.status==2)btn(body,"Complete Order",()->{if(!o.paid){toast("Confirm payment before completing.");return;}o.status=3;tab=3;d.dismiss();render();},true);
        d.show();
    }
    void applyDeliveryFee(Order o,long fee){o.fee=fee;render();details(o);toast("Delivery fee and order total updated.");}
    void editFee(Order o){
        EditText e=new EditText(this);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(String.format(Locale.US,"%.2f",o.fee/100.0));e.setSelectAllOnFocus(true);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Delivery fee (₱)")
            .setMessage(o.paid?"Correct the fee before printing. Confirm the corrected payment amount if this order is already paid.":"Enter 0 for free delivery.")
            .setView(e).setNegativeButton("Cancel",(dialog,which)->details(o)).setPositiveButton("Save",null).create();
        d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{
            final long fee;
            try{BigDecimal n=new BigDecimal(e.getText().toString());if(n.signum()<0||n.compareTo(new BigDecimal("999999"))>0)throw new Exception();fee=n.movePointRight(2).longValueExact();}
            catch(Exception ex){e.setError("Enter a valid non-negative amount (up to 2 decimals)");return;}
            if(o.paid&&fee!=o.fee){
                new AlertDialog.Builder(this).setTitle("Confirm payment correction")
                    .setMessage("Previous total: "+money(o.total())+"\nCorrected total: "+money(o.subtotal+fee)+"\n\nConfirm only if this is the actual amount received. The receipt and demo sales will reflect the corrected total.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Confirm correction",(dialog,which)->{d.dismiss();applyDeliveryFee(o,fee);}).show();
            }else{d.dismiss();applyDeliveryFee(o,fee);}
        }));d.show();
    }
    String receiptText(Order o){SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US);f.setTimeZone(TimeZone.getTimeZone("Asia/Manila"));return "TEAKAP MILKTEA BAR CO.\nMabalacat, Pampanga\n--------------------------------\nReceipt No.: "+code(o)+"\nDate: "+f.format(new Date(o.created))+"\nCustomer: Sample Customer\nContact: 09XX XXX XXXX\nDelivery Address:\nSample address, Mabalacat\n--------------------------------\nTOP TOTAL: "+money(o.total())+"\nTotal\n--------------------------------\nStrawberry & Cream\n1 x 90.00                 90.00\nB1G1 Milktea + CC\n1 x 150.00               150.00\nSiomai\n1 x 50.00                 50.00\nFrench Fries\n1 x 60.00                 60.00\n--------------------------------\nSubtotal: "+money(o.subtotal)+"\n"+(o.fee>0?"Delivery Fee: "+money(o.fee)+"\n":"")+"TOTAL: "+money(o.total())+"\nPayment: Cash on Delivery\nStatus: "+(o.paid?"Paid":"Unpaid")+"\n--------------------------------\nThank you po!\nFollow our Facebook Page:\nTeakap Mabalacat\nSAMPLE RECEIPT - DEMO ONLY\n";}
    void receipt(Order o){ScrollView s=new ScrollView(this);ImageView t=new ImageView(this);t.setAdjustViewBounds(true);t.setScaleType(ImageView.ScaleType.FIT_CENTER);t.setImageBitmap(receiptBitmap(receiptText(o)));s.addView(t,new ScrollView.LayoutParams(-1,-2));new AlertDialog.Builder(this).setTitle("Receipt preview · 57 mm roll").setView(s).setNegativeButton("Close",null).setPositiveButton("Print",(a,b)->print(receiptText(o))).show();}
    void showSales(){if(liveMode){label(content,"Live sales reports",22,INK,true);label(content,"Use the owner website for verified sales until the sales API is tested.",14,GRAY,false);return;}long total=0;int count=0;for(Order o:orders)if(o.status==3&&o.paid){total+=o.total();count++;}label(content,"Sales (demo)",24,INK,true);gap(content,16);label(content,"Today's completed orders",15,GRAY,false);label(content,money(total),32,GREEN,true);label(content,count+" completed paid orders",15,GRAY,false);gap(content,20);label(content,"This month (demo session)",15,GRAY,false);label(content,money(total),24,GREEN,true);}
    void showHistory(){if(liveMode){showLiveOrders(true);return;}label(content,"Completed orders",22,INK,true);gap(content,12);boolean any=false;for(Order o:orders)if(o.status==3){any=true;orderCard(o);}if(!any)label(content,"No completed orders.",15,GRAY,false);}
    void showSettings(){label(content,"Settings",24,INK,true);gap(content,18);liveSettings();label(content,"Notification sound",18,INK,true);gap(content,8);TextView level=text("Alarm volume: "+(silent?0:volume)+"%",16,INK,true);add(content,level);SeekBar seek=new SeekBar(this);seek.setMax(100);seek.setProgress(volume);seek.setEnabled(!silent);add(content,seek);seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}public void onProgressChanged(SeekBar s,int p,boolean from){if(from){volume=p;prefs.edit().putInt("volume",p).apply();level.setText("Alarm volume: "+p+"%");changeAlarmVolume(p);}}});Switch mute=new Switch(this);mute.setText("Silent mode");mute.setChecked(silent);add(content,mute);mute.setOnCheckedChangeListener((b,v)->{silent=v;prefs.edit().putBoolean("silent",v).apply();seek.setEnabled(!v);level.setText("Alarm volume: "+(v?0:volume)+"%");stopTone();});gap(content,8);Switch vib=new Switch(this);vib.setText("Vibration");vib.setChecked(vibrate);add(content,vib);vib.setOnCheckedChangeListener((b,v)->{vibrate=v;prefs.edit().putBoolean("vibrate",v).apply();});gap(content,12);label(content,"Alarm Sound Upload",16,INK,true);label(content,"Current sound: "+alarmSoundName(),14,GRAY,false);gap(content,8);btn(content,"Upload MP3",()->chooseAlarmMp3(),true);if(alarmFile().isFile())btn(content,"Restore Default Sound",()->restoreDefaultAlarm(),false);label(content,"MP3 files up to 20 MB. Saved on this device.",12,GRAY,false);gap(content,8);btn(content,"Test Alarm (5 seconds)",()->{testUntil=SystemClock.elapsedRealtime()+5000;if(!silent&&volume>0)playAlarmSound();toast(silent?"Silent mode is on":"Testing alarm");},false);gap(content,14);label(content,"Bluetooth printer",18,INK,true);label(content,printer.isEmpty()?"No printer selected":"Selected device: "+printer,14,GRAY,false);gap(content,8);btn(content,"Select Paired Printer",()->choosePrinter(),false);addPrintSizeSlider(content);btn(content,"Test Print",()->print("TEA KAP\n--------------------------------\nPrinter test - demo\nTOP TOTAL: ₱90.00\nTotal\n1 x 90.00      90.00\nTOTAL: ₱90.00\n--------------------------------\nThank you po!\n"),false);if(liveMode)return;gap(content,14);label(content,"Demo controls",18,INK,true);label(content,"Creates a local sample order; no real order or payment is sent.",14,GRAY,false);gap(content,8);btn(content,"Simulate New Order",()->{Order o=new Order();o.id=next++;orders.add(o);screen="Orders";tab=0;render();},true);}
    boolean bluetoothPermission(){if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},19);return false;}return true;}
    void choosePrinter(){if(!bluetoothPermission())return;BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();if(a==null||!a.isEnabled()){toast("Enable Bluetooth and pair your printer in Android settings first.");return;}ArrayList<BluetoothDevice> ds=new ArrayList<>(a.getBondedDevices());if(ds.isEmpty()){toast("Pair your printer in Android Bluetooth settings first.");return;}String[] labels=new String[ds.size()];for(int i=0;i<ds.size();i++)labels[i]=ds.get(i).getName()+"\n"+ds.get(i).getAddress();new AlertDialog.Builder(this).setTitle("Select paired printer").setItems(labels,(d,i)->{printer=ds.get(i).getAddress();prefs.edit().putString("printer",printer).apply();render();}).show();}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==19&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)choosePrinter();}
    void print(String message){if(!bluetoothPermission())return;if(printer.isEmpty()){toast("Select a paired printer in Settings first.");return;}String address=printer;new Thread(()->{try{BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();if(a==null||!a.isEnabled())throw new IOException("Bluetooth disabled");BluetoothDevice device=a.getRemoteDevice(address);UUID spp=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");try(BluetoothSocket socket=device.createRfcommSocketToServiceRecord(spp)){socket.connect();OutputStream stream=socket.getOutputStream();stream.write(new byte[]{27,64});stream.write(raster(message));stream.write(new byte[]{10,10,10});stream.flush();}runOnUiThread(()->toast("Print data sent. Check printer output."));}catch(Exception e){runOnUiThread(()->toast("Print failed: "+e.getMessage()));}}).start();}
    int printSize(){return Math.max(16,Math.min(32,prefs.getInt("receipt_text_size",24)));}
    void addPrintSizeSlider(LinearLayout parent){
        gap(parent,10);
        TextView sizeLabel=text("Receipt text size: "+printSize(),16,INK,true);add(parent,sizeLabel);
        SeekBar sizeSlider=new SeekBar(this);sizeSlider.setMax(16);sizeSlider.setProgress(printSize()-16);
        sizeSlider.setContentDescription("Receipt text size");add(parent,sizeSlider);
        LinearLayout ends=row();TextView small=text("Small",13,GRAY,false),large=text("Large",13,GRAY,false);
        ends.addView(small,new LinearLayout.LayoutParams(0,-2,1));ends.addView(large);add(parent,ends);
        TextView sample=text("Tea Kap   ₱350.00",printSize(),INK,true);sample.setGravity(Gravity.CENTER);add(parent,sample);
        sizeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                if(fromUser){int value=16+progress;prefs.edit().putInt("receipt_text_size",value).apply();sizeLabel.setText("Receipt text size: "+value);sample.setTextSize(value);}
            }
        });
        btn(parent,"Preview Receipt Size",()->receipt(new Order()),false);
        gap(parent,8);
    }
    void receiptPaint(Paint p,int style,int size){
        boolean bold=style==1||style==2||style==5;
        p.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        p.setFakeBoldText(bold);
        p.setTextSize(size+(style==5?14:style==1||style==2?4:0));
    }
    int receiptLineHeight(Paint p,int style,int size){
        if(style==3)return 14;
        receiptPaint(p,style,size);
        return (int)Math.ceil(p.descent()-p.ascent())+7;
    }
    Bitmap receiptBitmap(String message){
        final int width=384,margin=8,usable=width-2*margin,size=printSize();
        ArrayList<String> lines=new ArrayList<>();ArrayList<Integer> styles=new ArrayList<>();
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);
        String[] original=message.split("\n",-1);
        for(int i=0;i<original.length;i++){
            String line=original[i];if(i==original.length-1&&line.isEmpty())continue;
            if(line.matches("-{8,}")){lines.add("");styles.add(3);continue;}
            int style=i==0?1:line.startsWith("TOP TOTAL: ")?5:line.startsWith("TOTAL: ")?2:line.equals("Total")?6:0;
            if(style==5)line=line.substring("TOP TOTAL: ".length());
            if(style==2)line="Total\t"+line.substring("TOTAL: ".length());
            receiptPaint(p,style,size);
            if(style==2){
                String[] pair=line.split("\t",2);
                if(p.measureText(pair[0])+p.measureText(pair[1])+12<=usable){lines.add(line);styles.add(2);continue;}
                lines.add(pair[0]);styles.add(1);line=pair[1];style=5;receiptPaint(p,style,size);
            }
            if(style==0&&line.matches("^\\d+ x .*\\s{2,}\\S+$")){
                String[] parts=line.trim().split("\\s{2,}");
                if(parts.length==2&&p.measureText(parts[0])+p.measureText(parts[1])+12<=usable){lines.add(parts[0]+"\t"+parts[1]);styles.add(4);continue;}
                line=line.replaceAll("\\s{2,}"," ");
            }
            while(p.measureText(line)>usable){
                int fit=p.breakText(line,true,usable,null);if(fit<1)fit=1;
                int space=line.lastIndexOf(' ',fit-1);int cut=space>0?space:fit;
                lines.add(line.substring(0,cut));styles.add(style);
                line=line.substring(cut).trim();
            }
            lines.add(line);styles.add(style);
        }
        int h=16;for(int style:styles)h+=receiptLineHeight(p,style,size);
        Bitmap bitmap=Bitmap.createBitmap(width,h,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bitmap);canvas.drawColor(Color.WHITE);int y=8;
        for(int i=0;i<lines.size();i++){
            String line=lines.get(i);int style=styles.get(i);
            if(style==3){p.setStrokeWidth(2);canvas.drawLine(margin,y+6,width-margin,y+6,p);y+=14;continue;}
            receiptPaint(p,style,size);float baseline=y-p.ascent();
            if((style==2||style==4)&&line.contains("\t")){
                String[] pair=line.split("\t",2);canvas.drawText(pair[0],margin,baseline,p);canvas.drawText(pair[1],width-margin-p.measureText(pair[1]),baseline,p);
            }else{
                float x=style==1||style==5||style==6?Math.max(margin,(width-p.measureText(line))/2):margin;
                canvas.drawText(line,x,baseline,p);
            }
            y+=receiptLineHeight(p,style,size);
        }
        return bitmap;
    }
    byte[] raster(String message)throws IOException{
        Bitmap b=receiptBitmap(message);int width=b.getWidth(),h=b.getHeight(),bytes=width/8;
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int start=0;start<h;start+=128){int n=Math.min(128,h-start);out.write(new byte[]{29,118,48,0,(byte)bytes,0,(byte)(n&255),(byte)(n>>8)});for(int y=start;y<start+n;y++)for(int x=0;x<width;x+=8){int v=0;for(int k=0;k<8;k++)if(Color.red(b.getPixel(x+k,y))<160)v|=128>>k;out.write(v);}}
        b.recycle();return out.toByteArray();
    }
}
