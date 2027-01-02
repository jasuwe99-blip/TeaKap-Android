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
    final ChatSupport chatSupport=new ChatSupport(this);
    LinearLayout root, content; android.content.SharedPreferences prefs;
    String screen="Orders"; int tab=0, next=1, volume=80; boolean silent=false,vibrate=true,testing=false;
    ToneGenerator tone; MediaPlayer customPlayer; String printer=""; long testUntil=0;
    static final int PICK_ALARM_MP3=42;
    static final int SAVE_RECEIPT_JPG=43;
    Bitmap pendingReceiptPhoto;
    String pendingReceiptToken="";
    boolean savingReceiptPhoto=false;
    static final long MAX_ALARM_BYTES=20L*1024*1024;
    boolean customSoundFailed=false, importingSound=false;
    // Live preview uses the same authenticated API as the owner website.
    // Do not persist owner PINs or put a service-role key into the APK.
    static final String CLOUD_URL="https://jfmxqokkzyrthtpxgakl.supabase.co/functions/v1/teakap-api";
    boolean liveMode=true, cloudBusy=false, cloudFresh=false, visible=false;
    String cloudRole="";
    String cloudToken="", cloudKey=DeviceSession.PUBLIC_KEY, cloudMessage="Connecting…";
    JSONArray liveOrders=new JSONArray();
    int cloudEpoch=0;
    final Runnable cloudPoll=new Runnable(){public void run(){
        if(!visible)return;
        if(!cloudToken.isEmpty()&&!cloudBusy){
            if(!cloudToken.equals(DeviceSession.load(MainActivity.this).optString("token"))){
                cloudEpoch++;resetHistoryForSession();cloudToken="";cloudRole="";liveOrders=new JSONArray();cloudFresh=false;cloudMessage="Device authorization required";render();
            }else refreshCloud();
        }
        handler.postDelayed(this,5000);
    }};
    static JSONObject cloudCall(String key,JSONObject request)throws Exception{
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
            if(!result.optBoolean("success",false)||result.has("error")){
                if("android_copy_order".equals(request.optString("action")))throw new IOException(result.optString("message","Unable to authorize order copy"));
                throw new IOException("Website rejected the request");
            }
            return result;
        }finally{c.disconnect();}
    }
    void connectWebsite(){
        if(cloudBusy){toast("A request is in progress.");return;}
        LinearLayout form=vertical();form.setPadding(dp(20),dp(8),dp(20),dp(8));
        EditText user=new EditText(this);user.setHint("Owner or staff username");user.setSingleLine(true);
        EditText pin=new EditText(this);pin.setHint("PIN");pin.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        label(form,"Authorize this phone once using your existing account. The encrypted session is remembered for up to 30 days. Your PIN is not saved.",14,GRAY,false);
        add(form,user);add(form,pin);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Authorize Tea Kap device").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Authorize",null).create();
        d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{
            final String u=user.getText().toString().trim(),p=pin.getText().toString();
            if(u.isEmpty()||p.isEmpty()){toast("Enter your existing username and PIN.");return;}
            pin.setText("");d.dismiss();cloudBusy=true;
            final int epoch=++cloudEpoch;
            new Thread(()->{
                try{
                    JSONObject result=cloudCall(DeviceSession.PUBLIC_KEY,new JSONObject().put("action","android_login").put("username",u).put("pin",p));
                    String role=result.optString("role"),token=result.optString("token",result.optString("session_token"));
                    if(!("owner".equals(role)||"staff".equals(role))||token.trim().isEmpty())throw new IOException("Authorized session missing");
                    JSONArray rows=cloudCall(DeviceSession.PUBLIC_KEY,new JSONObject().put("action","get_orders").put("token",token)).getJSONArray("data");validateOrders(rows);
                    DeviceSession.save(this,token,role);
                    runOnUiThread(()->{
                        if(isDestroyed()||epoch!=cloudEpoch)return;
                        cloudBusy=false;cloudToken=token;cloudRole=role;cloudFresh=true;liveOrders=rows;
                        cloudMessage="Connected • live orders";screen="Orders";tab=0;render();startMonitor();toast("Device authorized.");
                    });
                }catch(Exception e){runOnUiThread(()->{if(isDestroyed()||epoch!=cloudEpoch)return;cloudBusy=false;toast("Authorization failed. Check your username, PIN and internet.");});}
            }).start();
        }));d.show();
    }
    boolean backgroundBatteryAllowed(){
        PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
        return pm!=null&&pm.isIgnoringBatteryOptimizations(getPackageName());
    }
    void allowBackgroundAlarms(){
        try{
            if(!backgroundBatteryAllowed()){
                Intent i=new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,android.net.Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }else if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
                startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));
            }else{
                startMonitor();toast("Background order monitoring enabled.");
            }
        }catch(Exception e){
            try{startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));}catch(Exception ignored){toast("Allow notifications and unrestricted battery use in Android Settings.");}
        }
    }
    private boolean alarmActivityResumed=false,notificationRequestInFlight=false;
    private final Runnable automaticAlarmSetup=()->offerBackgroundPermission();
    void scheduleAlarmSetup(){
        handler.removeCallbacks(automaticAlarmSetup);
        handler.postDelayed(automaticAlarmSetup,500);
    }
    void offerBackgroundPermission(){
        if(!visible||!alarmActivityResumed||isFinishing()||isDestroyed()||cloudToken.isEmpty()||notificationRequestInFlight)return;
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED&&!prefs.getBoolean("notification_permission_asked",false)){
            notificationRequestInFlight=true;
            prefs.edit().putBoolean("notification_permission_asked",true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},20);
            return;
        }
        if(backgroundBatteryAllowed()||prefs.getBoolean("automatic_alarm_setup_v2",false))return;
        // Android must ask the device user to approve the exemption. Never bypass consent.
        prefs.edit().putBoolean("automatic_alarm_setup_v2",true).apply();
        try{
            startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,android.net.Uri.parse("package:"+getPackageName())));
        }catch(RuntimeException e){
            toast("Allow unrestricted battery use in Tea Kap Settings to keep alarms active.");
        }
    }
    void startMonitor(){
        if(!visible||cloudToken.isEmpty())return;
        try{
            Intent intent=new Intent(this,OrderAlarmService.class);
            if(Build.VERSION.SDK_INT>=26)startForegroundService(intent);else startService(intent);
        }catch(Exception e){toast("Background monitoring could not start. Reopen Tea Kap.");}
        scheduleAlarmSetup();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;
        JSONObject saved=DeviceSession.load(this);
        String token=saved.optString("token");
        if(!token.equals(cloudToken)){
            cloudEpoch++;resetHistoryForSession();cloudBusy=false;cloudFresh=false;liveOrders=new JSONArray();
            cloudToken=token;cloudRole=saved.optString("role");cloudMessage=token.isEmpty()?"Device authorization required":"Connecting…";render();
        }
        startMonitor();handler.removeCallbacks(cloudPoll);handler.post(cloudPoll);chatSupport.start();
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);if(visible)chatSupport.openFromIntent();}
    @Override protected void onResume(){
        super.onResume();alarmActivityResumed=true;if(visible&&!cloudToken.isEmpty()){startMonitor();if(screen.equals("Settings"))render();}
    }
    @Override protected void onPause(){
        alarmActivityResumed=false;handler.removeCallbacks(automaticAlarmSetup);super.onPause();
    }
    @Override protected void onStop(){
        visible=false;chatSupport.stop();handler.removeCallbacks(cloudPoll);super.onStop();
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
    // The customer checkout stores this exact pickup marker in the address field.
    // Payment choice is independent of fulfillment type.
    boolean isSelfPickup(JSONObject o){
        return "Walk-in (Self Pickup)".equalsIgnoreCase(first(o,"delivery_address").trim());
    }
    String paymentLabel(JSONObject o){
        String method=first(o,"payment_method");
        if("Cash".equalsIgnoreCase(method))return "Cash Walk-in (Self Pick up)";
        if("COD".equalsIgnoreCase(method))return "Cash on Delivery";
        return method.isEmpty()?"Not provided":method;
    }
    String orderStatusLabel(JSONObject o){
        String status=liveStatus(o);
        if(isSelfPickup(o)&&(status.equals("out_for_delivery")||status.equals("ready")))return "Ready for Pickup";
        return display(o,"status","order_status");
    }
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
                    liveOrders=rows;cloudBusy=false;cloudFresh=true;cloudMessage="Connected • live orders";
                    if(changed&&(screen.equals("Orders")||screen.equals("History")))render();
                });
            }catch(Exception e){runOnUiThread(()->{
                if(isDestroyed()||epoch!=cloudEpoch)return;
                boolean wasFresh=cloudFresh;cloudBusy=false;cloudFresh=false;cloudMessage="Sync interrupted • retrying automatically";
                if(wasFresh&&(screen.equals("Orders")||screen.equals("History")))render();
            });}
        }).start();
    }
    final TimeZone historyZone=TimeZone.getTimeZone("Asia/Manila");
    String historyFrom="",historyTo="",historyTitle="";
    JSONArray historyRows=new JSONArray();
    boolean historyLoading=false,historyMore=false,historyFailed=false,historyCopiesOnly=false;
    int historyGeneration=0;
    Date orderCreatedDate(JSONObject o){return parseOrderTimestamp(first(o,"created_at"));}
    Date parseOrderTimestamp(String raw){
        if(raw.isEmpty())return null;
        String normalized=raw.trim().replace(' ','T');
        normalized=normalized.replaceFirst("(\\.\\d{3})\\d+","$1");
        if(normalized.matches(".*[+-]\\d{2}$"))normalized+=":00";
        java.util.regex.Matcher fraction=java.util.regex.Pattern.compile("\\.(\\d{1,2})(?=Z|[+-])").matcher(normalized);
        if(fraction.find())normalized=normalized.substring(0,fraction.end())+(fraction.group(1).length()==1?"00":"0")+normalized.substring(fraction.end());
        for(String pattern:new String[]{"yyyy-MM-dd'T'HH:mm:ss.SSSXXX","yyyy-MM-dd'T'HH:mm:ssXXX"}){
            try{
                SimpleDateFormat f=new SimpleDateFormat(pattern,Locale.US);
                f.setLenient(false);f.setTimeZone(TimeZone.getTimeZone("UTC"));
                java.text.ParsePosition pos=new java.text.ParsePosition(0);
                Date d=f.parse(normalized,pos);
                if(d!=null&&pos.getIndex()==normalized.length())return d;
            }catch(Exception ignored){}
        }
        return null;
    }
    String historyDate(Date date,String pattern){
        SimpleDateFormat f=new SimpleDateFormat(pattern,Locale.US);
        f.setTimeZone(historyZone);return f.format(date);
    }
    String advanceSchedule(JSONObject o){
        String raw=first(o,"pickup_at","delivery_at");
        if(raw.isEmpty())return "";
        Date date=parseOrderTimestamp(raw);
        String kind=!first(o,"pickup_at").isEmpty()?"Pickup":"Delivery";
        return kind+": "+(date==null?"Schedule unavailable":historyDate(date,"MMM d, yyyy h:mm a"))+" (PH time)";
    }
    String fulfillmentLabel(JSONObject o){
        if(!first(o,"pickup_at").isEmpty())return "ADVANCE ORDER - PICK UP";
        if(!first(o,"delivery_at").isEmpty())return "ADVANCE ORDER - DELIVERY";
        return isSelfPickup(o)?"WALK-IN (SELF PICKUP)":"DELIVERY";
    }
    String historyStamp(JSONObject o){
        Date d=orderCreatedDate(o);
        return d==null?"Date unavailable":historyDate(d,"MMM d, yyyy")+"\n"+historyDate(d,"h:mm a");
    }
    void resetHistoryForSession(){
        historyGeneration++;historyFrom="";historyTo="";historyTitle="";
        historyRows=new JSONArray();historyLoading=false;historyMore=false;historyFailed=false;
    }
    void pickHistoryDate(){
        String[] modes={"Specific date (month, day, year)","Entire month","Entire year"};
        new AlertDialog.Builder(this).setTitle("Search order history").setItems(modes,(dialog,mode)->{
            Calendar now=Calendar.getInstance(historyZone);
            if(mode==0){
                DatePickerDialog picker=new DatePickerDialog(this,(v,y,m,d)->applyHistoryRange(y,m,d,0),now.get(Calendar.YEAR),now.get(Calendar.MONTH),now.get(Calendar.DAY_OF_MONTH));
                picker.setTitle("Select order date");picker.show();
            }else{
                LinearLayout form=vertical();form.setPadding(dp(20),dp(8),dp(20),dp(8));
                NumberPicker year=new NumberPicker(this);year.setMinValue(2000);year.setMaxValue(now.get(Calendar.YEAR)+1);year.setValue(now.get(Calendar.YEAR));
                label(form,"Year",14,INK,true);add(form,year);
                NumberPicker month=new NumberPicker(this);month.setMinValue(1);month.setMaxValue(12);month.setDisplayedValues(new String[]{"January","February","March","April","May","June","July","August","September","October","November","December"});month.setValue(now.get(Calendar.MONTH)+1);
                if(mode==1){label(form,"Month",14,INK,true);add(form,month);}
                new AlertDialog.Builder(this).setTitle(mode==1?"Search by month":"Search by year").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Search",(d,w)->{year.clearFocus();month.clearFocus();applyHistoryRange(year.getValue(),mode==1?month.getValue()-1:0,1,mode);}).show();
            }
        }).setNegativeButton("Cancel",null).show();
    }
    void applyHistoryRange(int y,int m,int d,int mode){
        Calendar start=Calendar.getInstance(historyZone);start.clear();start.set(y,m,d);
        Calendar end=(Calendar)start.clone();
        end.add(mode==0?Calendar.DATE:mode==1?Calendar.MONTH:Calendar.YEAR,1);
        historyFrom=historyDate(start.getTime(),"yyyy-MM-dd");historyTo=historyDate(end.getTime(),"yyyy-MM-dd");
        historyTitle=historyDate(start.getTime(),mode==0?"MMM d, yyyy":mode==1?"MMMM yyyy":"yyyy");
        historyGeneration++;historyRows=new JSONArray();historyLoading=false;historyMore=false;historyFailed=false;
        if(historyCopiesOnly)render();else loadHistoryPage();
    }
    void loadHistoryPage(){
        if(historyLoading||historyFrom.isEmpty()||cloudToken.isEmpty())return;
        final int generation=historyGeneration,epoch=cloudEpoch,offset=historyRows.length();
        final String from=historyFrom,to=historyTo,t=cloudToken,k=cloudKey;
        historyLoading=true;historyFailed=false;render();
        new Thread(()->{
            try{
                JSONObject data=cloudCall(k,new JSONObject().put("action","android_history").put("token",t).put("from",from).put("to",to).put("offset",offset)).getJSONObject("data");
                JSONArray rows=data.getJSONArray("rows");validateOrders(rows);boolean more=data.getBoolean("has_more");
                runOnUiThread(()->{
                    if(isDestroyed()||generation!=historyGeneration||epoch!=cloudEpoch||!t.equals(cloudToken))return;
                    for(int i=0;i<rows.length();i++)historyRows.put(rows.optJSONObject(i));
                    historyMore=more;historyLoading=false;historyFailed=false;
                    if(screen.equals("History"))render();
                });
            }catch(Exception e){runOnUiThread(()->{
                if(isDestroyed()||generation!=historyGeneration||epoch!=cloudEpoch||!t.equals(cloudToken))return;
                historyLoading=false;historyFailed=true;
                if(screen.equals("History"))render();
            });}
        },"TeaKap-history-search").start();
    }
    void historySearchControls(){
        LinearLayout filters=row();
        Button live=button("Live Orders",()->{if(historyCopiesOnly){historyCopiesOnly=false;resetHistoryForSession();render();}},!historyCopiesOnly);
        Button copies=button("Copy Orders",()->{if(!historyCopiesOnly){historyCopiesOnly=true;resetHistoryForSession();render();}},historyCopiesOnly);
        filters.addView(live,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams right=new LinearLayout.LayoutParams(0,-2,1);right.leftMargin=dp(8);filters.addView(copies,right);add(content,filters);gap(content,8);
        LinearLayout tools=row();tools.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text(historyCopiesOnly?"Completed copies":cloudFresh?"Live history":"Last received orders",14,GRAY,true);
        tools.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button search=button("Search date",()->pickHistoryDate(),false);
        search.setContentDescription("Search orders by date, month or year");
        tools.addView(search,new LinearLayout.LayoutParams(-2,-2));add(content,tools);gap(content,6);
        label(content,(historyCopiesOnly?"Copy completion date and time":"Order placed date and time")+" · Philippine time",12,GRAY,false);
        if(!historyFrom.isEmpty()){
            gap(content,6);label(content,"Showing: "+historyTitle,15,GREEN,true);
            btn(content,"Clear search / All recent orders",()->{resetHistoryForSession();render();},false);
            if(historyLoading)label(content,"Searching cloud history…",14,GRAY,false);
            if(historyFailed){label(content,"Search could not load. Check connection and retry.",14,GRAY,true);btn(content,"Retry search",()->loadHistoryPage(),false);}
        }
    }
    void showLiveOrders(boolean history){
        if(cloudToken.isEmpty()){label(content,"Authorize this phone",18,INK,true);gap(content,8);label(content,"Use your Tea Kap account once to receive private customer orders automatically.",14,GRAY,false);gap(content,8);btn(content,"Authorize Device",()->connectWebsite(),true);return;}
        if(history)historySearchControls();
        boolean searched=history&&!historyFrom.isEmpty();
        if(history&&historyCopiesOnly){
            gap(content,12);
            if(!showCompletedCopies(searched))label(content,searched?"No copied orders found for this date.":"No copied orders yet.",16,GRAY,false);
            return;
        }
        if(!history)label(content,cloudFresh?"Live orders":"Last received orders • sync failed",14,GRAY,true);
        gap(content,12);boolean found=false;
        JSONArray shown=searched?historyRows:liveOrders;
        for(int i=0;i<shown.length();i++){
            JSONObject o=shown.optJSONObject(i);if(o==null)continue;
            int n=liveTab(o);
            if(history?!(n==3||liveStatus(o).equals("cancelled")):(n!=tab&&!(n<0&&tab==0&&!liveStatus(o).equals("cancelled"))))continue;
            found=true;
            LinearLayout card=vertical();card.setPadding(dp(16),dp(16),dp(16),dp(12));card.setBackground(bg(0xfff2f6f3,14));
            if(history){
                // Top-align the columns without baseline adjustment. Give date and time
                // independent wrap-content rows so neither can be clipped by the status text.
                LinearLayout heading=row();heading.setGravity(Gravity.TOP);heading.setBaselineAligned(false);
                heading.addView(orderChatHeading(o),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
                LinearLayout stamps=vertical();stamps.setGravity(Gravity.END|Gravity.TOP);stamps.setPadding(dp(8),0,0,dp(4));
                Date placed=orderCreatedDate(o);
                TextView dateLine=text(placed==null?"Date unavailable":historyDate(placed,"MMM d, yyyy"),12,GRAY,false);
                dateLine.setGravity(Gravity.END);dateLine.setIncludeFontPadding(true);
                stamps.addView(dateLine,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
                if(placed!=null){
                    TextView timeLine=text(historyDate(placed,"h:mm a"),12,GRAY,false);
                    timeLine.setGravity(Gravity.END);timeLine.setIncludeFontPadding(true);
                    stamps.addView(timeLine,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
                }
                heading.addView(stamps,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,0.85f));add(card,heading);
                LinearLayout historyPaymentRow=row();
                historyPaymentRow.addView(text(paymentLabel(o),14,GRAY,false),new LinearLayout.LayoutParams(0,-2,1));
                historyPaymentRow.addView(paymentStatusActions(o),new LinearLayout.LayoutParams(-2,-2));add(card,historyPaymentRow);
            }else add(card,paymentCardHeader(o));
            gap(card,8);label(card,display(o,"customer_name")+" · "+peso(o,"total","total_amount"),16,INK,true);
            label(card,fulfillmentLabel(o),13,GREEN,true);
            String schedule=advanceSchedule(o);
            if(!schedule.isEmpty())label(card,schedule,15,INK,true);
            if(!history)label(card,"Payment: "+paymentLabel(o),14,GRAY,false);
            btn(card,"View Order",()->liveDetails(o,searched),false);if(cloudFresh&&liveStatus(o).equals("pending"))btn(card,"Accept Order",()->confirmLiveStatus(o,"accepted","Accept Order"),true);add(content,card);gap(content,12);
        }
        if(!history&&tab==3&&showCompletedCopies(false))found=true;
        if(!found&&(!searched||(!historyLoading&&!historyFailed)))label(content,searched?"No orders found for this date.":"No orders in this section",16,GRAY,false);
        if(searched&&historyMore&&!historyLoading&&!historyFailed)btn(content,"Load more orders",()->loadHistoryPage(),false);
    }
    JSONObject currentLiveOrder(String id){
        for(int i=0;i<liveOrders.length();i++){JSONObject o=liveOrders.optJSONObject(i);if(o!=null&&id.equals(first(o,"id","order_id")))return o;}
        return null;
    }
    boolean validLiveOrder(JSONObject o){
        if(!liveMode||cloudToken.isEmpty()||!cloudFresh){toast("Reconnect or refresh website before processing orders.");return false;}
        if(cloudBusy){toast("Website request in progress. Try again.");return false;}
        String id=first(o,"id","order_id");
        try{UUID.fromString(id);}catch(Exception e){toast("Invalid order ID. No changes made.");return false;}
        JSONObject latest=currentLiveOrder(id);
        if(latest==null||!latest.toString().equals(o.toString())){toast("Order has changed. Reopen its details.");return false;}
        return true;
    }
    // Staff-only payment evidence. A method change without a reference or image
    // is not proof, and must not make the order-card arrow appear.
    LinkedHashSet<String> paymentReferenceEntries(JSONObject o){
        LinkedHashSet<String> refs=new LinkedHashSet<>();
        String raw=first(o,"payment_reference").trim();
        JSONObject review=o.optJSONObject("payment_review");
        if(review==null){if(!raw.isEmpty())refs.add("Reference: "+raw);return refs;}
        if(raw.startsWith("Recorded ref: ")){
            String value=raw.substring("Recorded ref: ".length());
            int cut=value.indexOf("\nCUSTOMER REQUEST");if(cut>=0)value=value.substring(0,cut);
            cut=value.indexOf("\nEarlier payment evidence:");if(cut>=0)value=value.substring(0,cut);
            if(!value.trim().isEmpty())refs.add("Recorded "+first(o,"payment_method")+" reference: "+value.trim());
        }
        JSONObject request=review.optJSONObject("request");
        if(request!=null&&!first(request,"reference").trim().isEmpty())
            refs.add(first(request,"method")+" reference: "+first(request,"reference").trim());
        JSONArray previous=review.optJSONArray("previous");
        if(previous!=null)for(int i=0;i<previous.length();i++){
            JSONObject entry=previous.optJSONObject(i);
            if(entry!=null&&!first(entry,"reference").trim().isEmpty())
                refs.add(first(entry,"method")+" reference: "+first(entry,"reference").trim());
        }
        return refs;
    }
    boolean hasPaymentScreenshot(JSONObject o){
        if(!first(o,"payment_screenshot").trim().isEmpty())return true;
        JSONObject review=o.optJSONObject("payment_review");if(review==null)return false;
        if(review.optBoolean("current_has_proof"))return true;
        JSONObject request=review.optJSONObject("request");if(request!=null&&request.optBoolean("has_proof"))return true;
        JSONArray previous=review.optJSONArray("previous");
        if(previous!=null)for(int i=0;i<previous.length();i++){
            JSONObject entry=previous.optJSONObject(i);if(entry!=null&&entry.optBoolean("has_proof"))return true;
        }
        return false;
    }
    boolean hasPaymentEvidence(JSONObject o){return hasPaymentScreenshot(o)||!paymentReferenceEntries(o).isEmpty();}
    LinearLayout paymentStatusActions(JSONObject o){
        LinearLayout container=row();container.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        String status=isPaid(o)?"Paid":isUnpaid(o)?"Unpaid":display(o,"payment_status");
        TextView badge=text(status,13,isPaid(o)?GREEN:0xff8a5a12,true);
        badge.setPadding(dp(7),dp(5),dp(7),dp(5));badge.setBackground(bg(isPaid(o)?0xffe2f4e8:0xfffff1d9,8));
        container.addView(badge,new LinearLayout.LayoutParams(-2,-2));
        if(hasPaymentEvidence(o)){
            // Compact 48 dp accessible download/evidence arrow. No empty placeholder.
            View arrow=new View(this){
                final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas){
                    super.onDraw(canvas);float cx=getWidth()/2f,cy=getHeight()/2f;
                    p.setColor(GREEN);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(2));p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
                    canvas.drawLine(cx,cy-dp(10),cx,cy+dp(3),p);
                    canvas.drawLine(cx-dp(5),cy-dp(2),cx,cy+dp(3),p);
                    canvas.drawLine(cx+dp(5),cy-dp(2),cx,cy+dp(3),p);
                    Path tray=new Path();tray.moveTo(cx-dp(10),cy+dp(4));tray.lineTo(cx-dp(10),cy+dp(10));tray.lineTo(cx+dp(10),cy+dp(10));tray.lineTo(cx+dp(10),cy+dp(4));canvas.drawPath(tray,p);
                }
            };
            arrow.setBackground(bg(0xffe2f4e8,10));arrow.setContentDescription("View payment proof");arrow.setFocusable(true);arrow.setClickable(true);
            arrow.setOnClickListener(v->openPaymentEvidence(o));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(48),dp(48));lp.leftMargin=dp(6);container.addView(arrow,lp);
        }
        return container;
    }
    LinearLayout orderChatHeading(JSONObject o){
        LinearLayout title=vertical();
        label(title,display(o,"order_number","id","order_id"),18,GREEN,true);
        LinearLayout statusRow=row();statusRow.setBaselineAligned(false);statusRow.setGravity(Gravity.CENTER_VERTICAL);
        View headset=chatSupport.orderButton(o);
        LinearLayout.LayoutParams iconParams=new LinearLayout.LayoutParams(dp(48),dp(48));
        iconParams.rightMargin=dp(8);
        statusRow.addView(headset,iconParams);
        statusRow.addView(text(orderStatusLabel(o),18,GREEN,true),new LinearLayout.LayoutParams(0,-2,1));
        add(title,statusRow);return title;
    }
    LinearLayout paymentCardHeader(JSONObject o){
        LinearLayout heading=row();heading.setBaselineAligned(false);heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(orderChatHeading(o),new LinearLayout.LayoutParams(0,-2,1));
        heading.addView(paymentStatusActions(o),new LinearLayout.LayoutParams(-2,-2));return heading;
    }
    interface PaymentImageLoader{void load(int index);}
    static final int SAVE_PAYMENT_PROOF=44;
    static final int MAX_PAYMENT_PROOF_BYTES=5*1024*1024;
    static class PaymentProofImage {
        final byte[] bytes;final String mime,extension;final Bitmap bitmap;
        PaymentProofImage(byte[] bytes,String mime,String extension,Bitmap bitmap){this.bytes=bytes;this.mime=mime;this.extension=extension;this.bitmap=bitmap;}
    }
    PaymentProofImage pendingPaymentProof;
    String pendingPaymentProofToken="";
    boolean savingPaymentProof=false;
    URL validatedPaymentProofUrl(String link)throws Exception{
        URL u=new URL(link),expected=new URL(CLOUD_URL);
        if(!"https".equalsIgnoreCase(u.getProtocol())||!expected.getHost().equalsIgnoreCase(u.getHost())||(u.getPort()!=-1&&u.getPort()!=443)||u.getUserInfo()!=null||!u.getPath().startsWith("/storage/v1/object/sign/teakap-payment-proofs/"))
            throw new IOException("Unrecognized private screenshot link");
        return u;
    }
    JSONArray paymentProofLinks(JSONObject response)throws Exception{
        JSONArray rows=response.optJSONArray("proofs"),valid=new JSONArray();
        if(rows!=null)for(int i=0;i<rows.length()&&valid.length()<10;i++){
            JSONObject entry=rows.optJSONObject(i);if(entry==null)continue;
            try{validatedPaymentProofUrl(first(entry,"url"));valid.put(entry);}catch(Exception ignored){}
        }
        if(valid.length()==0&&!first(response,"url").isEmpty()){
            validatedPaymentProofUrl(first(response,"url"));
            valid.put(new JSONObject().put("url",first(response,"url")).put("label",first(response,"proof_note").isEmpty()?"Payment screenshot":first(response,"proof_note")));
        }
        return valid;
    }
    PaymentProofImage fetchPaymentProof(String signedUrl)throws Exception{
        URL url=validatedPaymentProofUrl(signedUrl);
        HttpsURLConnection connection=(HttpsURLConnection)url.openConnection();
        byte[] bytes;
        try{
            connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(12000);connection.setReadTimeout(12000);
            if(connection.getResponseCode()!=200)throw new IOException("Screenshot unavailable");
            int length=connection.getContentLength();if(length>MAX_PAYMENT_PROOF_BYTES)throw new IOException("Screenshot too large");
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=connection.getInputStream()){
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){if(out.size()+n>MAX_PAYMENT_PROOF_BYTES)throw new IOException("Screenshot too large");out.write(buffer,0,n);}
            }
            bytes=out.toByteArray();
        }finally{connection.disconnect();}
        if(bytes.length<12)throw new IOException("Invalid screenshot");
        String mime,ext;
        if((bytes[0]&255)==255&&(bytes[1]&255)==216&&(bytes[2]&255)==255){mime="image/jpeg";ext="jpg";}
        else if((bytes[0]&255)==137&&bytes[1]==80&&bytes[2]==78&&bytes[3]==71&&bytes[4]==13&&bytes[5]==10&&bytes[6]==26&&bytes[7]==10){mime="image/png";ext="png";}
        else if(bytes[0]=='R'&&bytes[1]=='I'&&bytes[2]=='F'&&bytes[3]=='F'&&bytes[8]=='W'&&bytes[9]=='E'&&bytes[10]=='B'&&bytes[11]=='P'){mime="image/webp";ext="webp";}
        else throw new IOException("Unsupported screenshot format");
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
        if(bounds.outWidth<=0||bounds.outHeight<=0)throw new IOException("Invalid image");
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inSampleSize=1;
        while(Math.max(bounds.outWidth,bounds.outHeight)/opts.inSampleSize>1600)opts.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
        if(image==null)throw new IOException("Cannot display screenshot");
        return new PaymentProofImage(bytes,mime,ext,image);
    }
    void openPaymentEvidence(JSONObject order){
        if(!hasPaymentEvidence(order))return;
        final String token=cloudToken,key=cloudKey,id=first(order,"id","order_id");
        if(!copySessionValid(token)){toast("Reconnect this authorized device first.");return;}
        try{UUID.fromString(id);}catch(Exception e){toast("Invalid order.");return;}
        LinearLayout body=vertical();body.setPadding(dp(20),dp(8),dp(20),dp(16));
        LinkedHashSet<String> refs=paymentReferenceEntries(order);
        if(!refs.isEmpty()){
            label(body,"Payment reference",16,INK,true);
            for(String reference:refs){TextView referenceText=text(reference,16,INK,false);referenceText.setTextIsSelectable(true);add(body,referenceText);}
            gap(body,12);
        }
        boolean hasScreenshot=hasPaymentScreenshot(order);
        TextView proofStatus=text(hasScreenshot?"Loading payment screenshot…":"",14,GRAY,false);
        Spinner selector=new Spinner(this);selector.setVisibility(View.GONE);
        ImageView screenshot=new ImageView(this);screenshot.setAdjustViewBounds(true);screenshot.setMaxHeight(dp(420));screenshot.setScaleType(ImageView.ScaleType.FIT_CENTER);screenshot.setVisibility(View.GONE);
        final PaymentProofImage[] selectedImage={null};final int[] generation={0};
        Button download=button("↓ Save screenshot",()->{if(selectedImage[0]!=null&&copySessionValid(token))savePaymentEvidence(order,selectedImage[0],token);},false);
        download.setVisibility(View.GONE);
        if(hasScreenshot){
            label(body,"Payment screenshot",16,INK,true);add(body,selector);add(body,proofStatus);add(body,screenshot);add(body,download);gap(body,10);
        }
        label(body,"Verify the actual transfer before confirming payment.",13,GRAY,false);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Payment proof — #"+display(order,"order_number","id")).setView(scroll).setNegativeButton("Close",null).create();
        dialog.setOnDismissListener(v->{generation[0]++;selectedImage[0]=null;screenshot.setImageDrawable(null);});dialog.show();
        if(!hasScreenshot)return;
        // Retrieve evidence only from the authenticated Edge Function; URLs remain private and short-lived.
        new Thread(()->{
            try{
                JSONArray links=paymentProofLinks(cloudCall(key,new JSONObject().put("action","get_payment_proof").put("token",token).put("order_id",id)));
                runOnUiThread(()->{
                    if(isDestroyed()||!dialog.isShowing()||!copySessionValid(token))return;
                    if(links.length()==0){proofStatus.setText("Screenshot unavailable. Try again.");return;}
                    ArrayList<String> labels=new ArrayList<>();
                    for(int i=0;i<links.length();i++){JSONObject proof=links.optJSONObject(i);String name=first(proof,"label");labels.add(name.isEmpty()?"Screenshot "+(i+1):name);}
                    ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);selector.setAdapter(adapter);
                    selector.setVisibility(links.length()>1?View.VISIBLE:View.GONE);
                    final int[] selectedIndex={-1};
                    PaymentImageLoader load=index->{
                        if(selectedIndex[0]==index)return;selectedIndex[0]=index;
                        final int attempt=++generation[0];selectedImage[0]=null;screenshot.setImageDrawable(null);screenshot.setVisibility(View.GONE);download.setVisibility(View.GONE);
                        proofStatus.setText(labels.get(index)+" — Loading…");
                        new Thread(()->{
                            try{
                                // Request fresh signed URLs for each chosen image, so long-open popups do not reuse expired links.
                                JSONArray fresh=paymentProofLinks(cloudCall(key,new JSONObject().put("action","get_payment_proof").put("token",token).put("order_id",id)));
                                JSONObject row=fresh.optJSONObject(index);if(row==null)throw new IOException("Screenshot list changed");
                                PaymentProofImage proof=fetchPaymentProof(first(row,"url"));
                                runOnUiThread(()->{
                                    if(isDestroyed()||!dialog.isShowing()||attempt!=generation[0]||!copySessionValid(token))return;
                                    selectedImage[0]=proof;screenshot.setImageBitmap(proof.bitmap);screenshot.setVisibility(View.VISIBLE);download.setVisibility(View.VISIBLE);
                                    String name=first(row,"label");proofStatus.setText(name.isEmpty()?"Customer payment screenshot":name);
                                });
                            }catch(Exception e){runOnUiThread(()->{if(!isDestroyed()&&dialog.isShowing()&&attempt==generation[0])proofStatus.setText("Could not load screenshot. Close and reopen to retry.");});}
                        },"TeaKap-payment-image").start();
                    };
                    if(links.length()>1)selector.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                        public void onItemSelected(AdapterView<?> parent,View view,int position,long row){load.load(position);}
                        public void onNothingSelected(AdapterView<?> parent){}
                    });
                    load.load(0);
                });
            }catch(Exception e){runOnUiThread(()->{if(!isDestroyed()&&dialog.isShowing())proofStatus.setText("Unable to retrieve screenshot. Check connection and retry.");});}
        },"TeaKap-payment-proof").start();
    }
    void savePaymentEvidence(JSONObject order,PaymentProofImage image,String token){
        if(savingPaymentProof||pendingPaymentProof!=null){toast("A screenshot download is already in progress.");return;}
        if(!copySessionValid(token)){toast("Reconnect to download payment proof.");return;}
        String number=first(order,"order_number","id").replaceAll("[^A-Za-z0-9._-]","_");if(number.length()>60)number=number.substring(0,60);
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType(image.mime);
        intent.putExtra(Intent.EXTRA_TITLE,"TeaKap-Payment-Proof-"+number+"."+image.extension);
        pendingPaymentProof=image;pendingPaymentProofToken=token;
        try{startActivityForResult(intent,SAVE_PAYMENT_PROOF);}catch(ActivityNotFoundException e){pendingPaymentProof=null;pendingPaymentProofToken="";toast("No file-saving application available.");}
    }
    void finishPaymentProof(int result,Intent data){
        PaymentProofImage proof=pendingPaymentProof;String token=pendingPaymentProofToken;pendingPaymentProof=null;pendingPaymentProofToken="";
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        if(proof==null||!copySessionValid(token)){toast("Reopen the payment proof to download again.");return;}
        android.net.Uri uri=data.getData();savingPaymentProof=true;
        new Thread(()->{
            try{
                if(!copySessionValid(token))throw new IOException("Device session changed");
                try(OutputStream out=getContentResolver().openOutputStream(uri,"w")){if(out==null)throw new IOException("File unavailable");out.write(proof.bytes);out.flush();}
                runOnUiThread(()->{savingPaymentProof=false;toast("Payment screenshot downloaded.");});
            }catch(Exception e){runOnUiThread(()->{savingPaymentProof=false;toast("Payment screenshot download failed.");});}
        },"TeaKap-payment-save").start();
    }

    boolean isPaid(JSONObject o){return "paid".equalsIgnoreCase(first(o,"payment_status"));}
    boolean isUnpaid(JSONObject o){return "unpaid".equalsIgnoreCase(first(o,"payment_status"));}
    boolean canConfirmPayment(JSONObject o){return isUnpaid(o)&&Arrays.asList("pending","accepted","preparing","out_for_delivery").contains(liveStatus(o));}
    boolean canEditFee(JSONObject o){
        return ("owner".equals(cloudRole)||"staff".equals(cloudRole))&&liveTab(o)>=0&&liveTab(o)<=3
            &&(isPaid(o)||(isUnpaid(o)&&liveTab(o)<3));
    }
    void liveMutation(JSONObject o,String action,JSONObject payload,int targetTab,Runnable after){
        if(!validLiveOrder(o))return;
        final int epoch=cloudEpoch;final String k=cloudKey,t=cloudToken;
        final String id=first(o,"id","order_id");
        cloudBusy=true;
        new Thread(()->{
            boolean acknowledged=false;
            try{
                payload.put("action",action).put("order_id",id).put("token",t);
                cloudCall(k,payload);acknowledged=true;
                JSONArray rows=cloudCall(k,new JSONObject().put("action","get_orders").put("token",t)).getJSONArray("data");validateOrders(rows);
                runOnUiThread(()->{
                    if(isDestroyed()||epoch!=cloudEpoch)return;
                    liveOrders=rows;cloudBusy=false;cloudFresh=true;cloudMessage="Connected • live orders";
                    startMonitor();
                    screen="Orders";tab=targetTab;render();
                    JSONObject updated=currentLiveOrder(id);
                    if(updated!=null){
                        for(int i=0;i<historyRows.length();i++){
                            JSONObject row=historyRows.optJSONObject(i);
                            if(row!=null&&id.equals(first(row,"id","order_id")))try{historyRows.put(i,updated);}catch(JSONException ignored){}
                        }
                    }
                    if(updated==null){toast("Website accepted the action. Order no longer in list.");return;}
                    toast("Website accepted the action. Order refreshed.");
                    if(after!=null)after.run();
                });
            }catch(Exception ex){
                final boolean saved=acknowledged;
                runOnUiThread(()->{
                    if(isDestroyed()||epoch!=cloudEpoch)return;
                    cloudBusy=false;cloudFresh=false;cloudMessage="Action not verified • refreshing orders";render();
                    toast(saved?"Action accepted, but refresh failed. Check order before retrying.":"Action not verified. Check updated order before retrying.");
                    if(liveMode&&!cloudToken.isEmpty())refreshCloud();
                });
            }
        }).start();
    }
    void confirmLiveStatus(JSONObject o,String next,String title){
        if(!validLiveOrder(o))return;
        String from=liveStatus(o);
        boolean allowed=(from.equals("pending")&&next.equals("accepted"))||
            (from.equals("accepted")&&next.equals("preparing"))||
            (from.equals("preparing")&&next.equals("out_for_delivery"))||
            (from.equals("out_for_delivery")&&next.equals("completed")&&isPaid(o));
        if(!allowed){toast("Invalid status change or payment not yet confirmed.");return;}
        new AlertDialog.Builder(this).setTitle(title).setMessage("Update order "+display(o,"order_number","id")+" on the website?")
            .setNegativeButton("Cancel",null).setPositiveButton("Confirm",(d,w)->{
                try{
                    int target=next.equals("completed")?3:next.equals("out_for_delivery")?2:1;
                    liveMutation(o,"update_order_status",new JSONObject().put("status",next),target,null);
                }catch(JSONException e){toast("Could not prepare request.");}
            }).show();
    }
    void editLiveFee(JSONObject o){
        if(!canEditFee(o)||!isUnpaid(o)||!validLiveOrder(o))return;
        EditText e=new EditText(this);e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(first(o,"delivery_fee"));e.setSelectAllOnFocus(true);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Delivery fee (₱)").setMessage("Optional for delivery and walk-in orders. Leave blank or enter 0 for no fee. Only unpaid orders may be changed.")
            .setView(e).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{
            try{
                String raw=e.getText().toString().trim();
                BigDecimal fee=new BigDecimal(raw.isEmpty()?"0":raw).setScale(2,java.math.RoundingMode.UNNECESSARY);
                if(fee.signum()<0||fee.compareTo(new BigDecimal("999999"))>0)throw new Exception();
                JSONObject p=new JSONObject().put("delivery_fee",fee.doubleValue());
                d.dismiss();liveMutation(o,"set_delivery_fee",p,Math.max(0,liveTab(o)),null);
            }catch(Exception ex){e.setError("Enter a valid non-negative amount, up to 2 decimal places.");}
        }));d.show();
    }
    void confirmLivePayment(JSONObject o){
        if(!canConfirmPayment(o)||!validLiveOrder(o))return;
        String total=peso(o,"total","total_amount");
        if(total.equals("Not provided")){toast("Missing order total.");return;}
        new AlertDialog.Builder(this).setTitle("Confirm Payment").setMessage("Confirm only after checking the actual funds received.\n\nAmount: "+total+"\nPayment: "+paymentLabel(o))
            .setNegativeButton("Cancel",null).setPositiveButton("Payment received",(d,w)->liveMutation(o,"confirm_payment",new JSONObject(),Math.max(0,liveTab(o)),null)).show();
    }
    void editPaidDeliveryFee(JSONObject o){
        if(!isPaid(o)||!canEditFee(o)||!validLiveOrder(o))return;
        LinearLayout form=vertical();form.setPadding(dp(20),dp(8),dp(20),dp(8));
        label(form,"Correct the recorded fee only if the corrected total matches the amount actually received or a refund has already been made. Sales and receipt totals will be corrected together.",14,GRAY,false);
        EditText fee=new EditText(this);fee.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);fee.setText(first(o,"delivery_fee"));fee.setHint("Delivery fee (₱)");fee.setSelectAllOnFocus(true);
        EditText reason=new EditText(this);reason.setHint("Reason for correction (optional)");add(form,fee);add(form,reason);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Correct Paid Delivery Fee").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Review",null).create();
        d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{
            try{
                String raw=fee.getText().toString().trim();
                BigDecimal amount=new BigDecimal(raw.isEmpty()?"0":raw).setScale(2,java.math.RoundingMode.UNNECESSARY);
                if(amount.signum()<0||amount.compareTo(new BigDecimal("999999"))>0)throw new IllegalArgumentException();
                String why=reason.getText().toString().trim();if(why.isEmpty())why="Delivery fee edited in Android app";
                if(why.length()<3||why.length()>300){reason.setError("Enter a reason (3–300 characters) or leave blank.");return;}
                BigDecimal previous=new BigDecimal(first(o,"delivery_fee"));
                if(amount.compareTo(previous)==0){fee.setError("Enter a different fee.");return;}
                BigDecimal total=new BigDecimal(first(o,"subtotal")).add(amount);
                JSONObject payload=new JSONObject().put("delivery_fee",amount.toPlainString()).put("previous_fee",previous.toPlainString()).put("reason",why);
                new AlertDialog.Builder(this).setTitle("Confirm recorded payment correction").setMessage("Previous total: "+peso(o,"total")+"\nCorrected total: ₱"+total.toPlainString()+"\n\nConfirm that this reflects the actual net payment received.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Confirm correction",(a,b)->{d.dismiss();liveMutation(o,"correct_paid_delivery_fee",payload,Math.max(0,liveTab(o)),null);}).show();
            }catch(Exception e){fee.setError("Enter a valid non-negative fee with up to 2 decimals.");}
        }));d.show();
    }
    // Display saved order options as staff-readable text, never as raw JSON or IDs.
    String optionText(JSONObject option,String... keys){
        for(String key:keys){
            Object value=option.opt(key);
            if(value instanceof String||value instanceof Number){
                String text=value.toString().trim();
                if(!text.isEmpty())return text;
            }
        }
        return "";
    }
    ArrayList<String> readableOrderOptions(JSONObject item){
        ArrayList<String> lines=new ArrayList<>();
        Object raw=item.opt("selected_options");
        String sugar=optionText(item,"sugar_level");
        String selectedSugar="";
        boolean unreadable=false;
        JSONArray choices=null;
        try{
            if(raw instanceof String){
                String stored=((String)raw).trim();
                raw=stored.isEmpty()?null:new JSONTokener(stored).nextValue();
            }
            if(raw instanceof JSONArray)choices=(JSONArray)raw;
            else if(raw instanceof JSONObject){
                JSONObject single=(JSONObject)raw;
                if(single.length()>0){
                    if(single.has("name")||single.has("option_name"))choices=new JSONArray().put(single);
                    else unreadable=true;
                }
            }else if(raw!=null&&raw!=JSONObject.NULL)unreadable=true;
        }catch(Exception e){unreadable=true;}
        if(choices!=null){
            for(int i=0;i<choices.length();i++){
                JSONObject option=choices.optJSONObject(i);
                if(option==null){unreadable=true;continue;}
                String name=optionText(option,"name","option_name");
                String group=optionText(option,"group","group_name");
                if(name.isEmpty()){unreadable=true;continue;}
                if(group.equalsIgnoreCase("2nd Flavor"))group="Second Flavor";
                String normalized=group.toLowerCase(Locale.ROOT).replaceAll("[^a-z]","");
                if(normalized.equals("sugar")||normalized.equals("sugarlevel")){
                    selectedSugar=name;group="Sugar Level";
                }
                String line=(group.isEmpty()?"Option":group)+": "+name;
                String price=optionText(option,"extra_price");
                if(!price.isEmpty()){
                    try{
                        BigDecimal amount=new BigDecimal(price);
                        if(amount.signum()!=0)line+=" ("+(amount.signum()>0?"+":"−")+"₱"+amount.abs().setScale(2,java.math.RoundingMode.HALF_UP).toPlainString()+")";
                    }catch(NumberFormatException e){line+=" (extra price unavailable)";}
                }
                lines.add(line);
            }
        }
        if(!sugar.isEmpty()){
            if(selectedSugar.isEmpty())lines.add(0,"Sugar Level: "+sugar);
            else if(!sugar.equalsIgnoreCase(selectedSugar))lines.add("Recorded sugar: "+sugar+" (please verify)");
        }
        if(unreadable)lines.add("Some choices could not be displayed. Check the original order before preparing.");
        return lines;
    }
    void liveDetails(JSONObject o){liveDetails(o,false);}
    void liveDetails(JSONObject o,boolean historicalSearch){
        LinearLayout body=vertical();body.setPadding(dp(20),dp(12),dp(20),dp(12));
        label(body,"Order placed: "+historyStamp(o).replace('\n',' ')+" (PH time)",14,GRAY,false);gap(body,8);
        String addr=first(o,"delivery_address");
        String lat=first(o,"gps_latitude"),lon=first(o,"gps_longitude");
        String gps=lat.isEmpty()||lon.isEmpty()?"":lat+", "+lon;
        boolean pickup=isSelfPickup(o);
        String destination=pickup?"":(gps.isEmpty()?addr:gps);
        label(body,fulfillmentLabel(o),16,GREEN,true);
        String schedule=advanceSchedule(o);
        if(!schedule.isEmpty()){label(body,schedule,17,INK,true);gap(body,8);}
        label(body,"Customer: "+display(o,"customer_name")+"\nContact: "+display(o,"mobile_number","customer_phone")+(pickup?"\nPickup at Tea Kap":"\nDelivery address: "+(addr.isEmpty()?(gps.isEmpty()?"Not provided":"GPS location"):addr))+"\nPayment: "+paymentLabel(o)+" · "+display(o,"payment_status"),15,INK,false);
        if(!pickup&&!gps.isEmpty())label(body,"GPS: "+gps,14,GRAY,false);
        if(!destination.isEmpty())btn(body,"Open Google Maps",()->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query="+android.net.Uri.encode(destination))));}catch(Exception e){toast("No map application available.");}
        },false);
        if(!destination.isEmpty())btn(body,"Copy Address",()->{android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(cm!=null){cm.setPrimaryClip(ClipData.newPlainText("Delivery address",addr.isEmpty()?gps:addr));toast("Address copied");}},false);
        if(!first(o,"payment_reference").isEmpty())label(body,"Payment reference: "+first(o,"payment_reference"),14,GRAY,false);
        gap(body,12);JSONArray items=o.optJSONArray("items");if(items==null)items=o.optJSONArray("order_items");
        if(items!=null){
            for(int i=0;i<items.length();i++){
                JSONObject item=items.optJSONObject(i);
                if(item==null)continue;
                LinearLayout itemBlock=vertical();
                label(itemBlock,display(item,"quantity","qty")+" × "+display(item,"product_name","name")+"  "+peso(item,"unit_price"),15,INK,true);
                for(String choice:readableOrderOptions(item)){
                    TextView detail=text(choice,13,INK,false);
                    detail.setPadding(dp(12),dp(2),0,0);
                    add(itemBlock,detail);
                }
                add(body,itemBlock);gap(body,12);
            }
        }
        else label(body,"Order items not included in API response.",14,GRAY,false);
        gap(body,12);label(body,"Subtotal: "+peso(o,"subtotal")+"\nDelivery fee: "+peso(o,"delivery_fee")+"\nTotal: "+peso(o,"total","total_amount"),17,INK,true);
        ScrollView sv=new ScrollView(this);sv.addView(body);
        LinearLayout title=paymentCardHeader(o);
        title.setPadding(dp(20),dp(14),dp(16),dp(4));
        AlertDialog dlg=new AlertDialog.Builder(this).setCustomTitle(title).setView(sv).setNegativeButton("Close",null).create();
        if(liveTab(o)>=0&&liveTab(o)<=3){
            btn(body,"Add / Edit Delivery Fee (optional)",()->{
                if(!cloudFresh){toast("Reconnect to update the delivery fee.");return;}
                JSONObject current=currentLiveOrder(first(o,"id","order_id"));
                if(current==null){toast("Refresh orders before editing the delivery fee.");return;}
                if(!canEditFee(current)){toast("This order's fee cannot be changed.");return;}
                if(!validLiveOrder(current))return;
                dlg.dismiss();
                if(isPaid(current))editPaidDeliveryFee(current);
                else editLiveFee(current);
            },false);
        }
        if(historicalSearch){

            label(body,"Historical search result • order status read-only",14,GRAY,false);
        }else if(cloudFresh){
            String status=liveStatus(o);
            if(status.equals("pending"))btn(body,"Accept Order",()->{dlg.dismiss();confirmLiveStatus(o,"accepted","Accept Order");},true);
            if(status.equals("accepted"))btn(body,"Start Preparing",()->{dlg.dismiss();confirmLiveStatus(o,"preparing","Start Preparing");},true);
            if(!status.equals("pending")){
                if(canConfirmPayment(o))btn(body,"Confirm Payment Received",()->{dlg.dismiss();confirmLivePayment(o);},false);
            }
            if(status.equals("preparing")){
                String nextLabel=pickup?"Ready for Pickup":"Out for Delivery";
                btn(body,nextLabel,()->{dlg.dismiss();confirmLiveStatus(o,"out_for_delivery",nextLabel);},true);
            }
            if(status.equals("out_for_delivery"))btn(body,"Complete Order",()->{if(!isPaid(o)){toast("Confirm payment before completing.");return;}dlg.dismiss();confirmLiveStatus(o,"completed","Complete Order");},true);

        }else label(body,"Sync is unavailable. Processing disabled until refreshed.",14,GRAY,false);
        if(historicalSearch||cloudFresh){
            if(isPaid(o))btn(body,"Receipt Preview / Print",()->showLiveReceipt(o,historicalSearch),false);
            btn(body,"Download Receipt Photo (JPG)",()->downloadLivePhoto(o,historicalSearch),false);
        }
        if(liveTab(o)>=1&&liveTab(o)<=3)btn(body,"Copy Order",()->{dlg.dismiss();askCopyPin(o);},false);
        dlg.show();
    }
    long exactCents(JSONObject o,String... keys)throws Exception{
        BigDecimal value=new BigDecimal(first(o,keys));
        if(value.signum()<0)throw new Exception("Negative amount");
        return value.movePointRight(2).longValueExact();
    }
    String receiptPaymentLabel(JSONObject o){
        String method=first(o,"payment_method");
        if("Cash".equalsIgnoreCase(method)||("COD".equalsIgnoreCase(method)&&isSelfPickup(o)))return "Cash";
        return paymentLabel(o);
    }
    String liveReceiptText(JSONObject o)throws Exception{
        boolean cancelled=liveStatus(o).equals("cancelled")||liveStatus(o).equals("canceled");
        boolean paid=isPaid(o)&&!cancelled;
        long subtotal=exactCents(o,"subtotal"),fee=exactCents(o,"delivery_fee"),total=exactCents(o,"total","total_amount");
        if(Math.addExact(subtotal,fee)!=total)throw new Exception("Order totals do not match");
        JSONArray items=o.optJSONArray("items");if(items==null)items=o.optJSONArray("order_items");
        if(items==null||items.length()==0)throw new Exception("Missing order items");
        String number=first(o,"order_number","receipt_number");if(number.isEmpty())throw new Exception("Missing order number");
        Date created=orderCreatedDate(o);
        String receiptDate=created==null?display(o,"created_at"):historyDate(created,"MMM d, yyyy h:mm a");
        String schedule=advanceSchedule(o);
        String scheduleText=schedule.isEmpty()?"":"\n"+fulfillmentLabel(o)+"\n"+schedule;
        StringBuilder b=new StringBuilder("TEAKAP MILKTEA BAR CO.\n5309 Malipajo St. Ninabel Subdivision\nDau, Mabalacat, Pampanga\n--------------------------------\n"+(paid?"":cancelled?"CANCELLED ORDER\n":"ORDER SUMMARY\n")+"Order #: "+number+"\nDate: "+receiptDate+"\nStore 📞#: 0946-400-3539"+scheduleText+"\nCustomer: "+display(o,"customer_name")+"\nContact: "+display(o,"mobile_number","customer_phone")+(isSelfPickup(o)?"":"\nDelivery Address:\n"+display(o,"delivery_address"))+"\n--------------------------------\nTOP TOTAL: "+money(total)+"\nTotal\n--------------------------------\n");
        long sum=0;
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);int qty=Integer.parseInt(first(item,"quantity","qty"));if(qty<=0)throw new Exception("Invalid quantity");
            long unit=exactCents(item,"unit_price");
            long line=Math.multiplyExact(unit,qty);
            if(!first(item,"line_total","total").isEmpty()&&line!=exactCents(item,"line_total","total"))throw new Exception("Item total differs");
            sum=Math.addExact(sum,line);
            b.append(display(item,"product_name","name")).append("\n").append(qty).append(" x ").append(money(unit)).append("   ").append(money(line)).append("\n");
        }
        if(sum!=subtotal)throw new Exception("Items do not match order subtotal");
        return b.append("--------------------------------\nSubtotal: ").append(money(subtotal)).append("\n").append(fee>0?"Delivery Fee: "+money(fee)+"\n":"").append("TOTAL: ").append(money(total)) .append("\nPayment: ").append(receiptPaymentLabel(o)).append("\n--------------------------------\nThank you po!\n").toString();
    }
    boolean validReceiptSource(JSONObject o,boolean historicalSearch){
        if(!historicalSearch)return validLiveOrder(o);
        if(!liveMode||cloudToken.isEmpty()||!cloudToken.equals(DeviceSession.load(this).optString("token"))){
            toast("Reconnect to view this receipt.");return false;
        }
        String id=first(o,"id","order_id");
        try{UUID.fromString(id);}catch(Exception e){toast("Invalid order ID.");return false;}
        JSONObject current=currentLiveOrder(id);
        if(current!=null&&!current.toString().equals(o.toString())){
            toast("Order has changed. Refresh its history before downloading.");return false;
        }
        for(int i=0;i<historyRows.length();i++){
            JSONObject row=historyRows.optJSONObject(i);
            if(row!=null&&id.equals(first(row,"id","order_id"))&&row.toString().equals(o.toString()))return true;
        }
        toast("Refresh order history and reopen this receipt.");return false;
    }
    void showLiveReceipt(JSONObject o){showLiveReceipt(o,false);}
    void showLiveReceipt(JSONObject o,boolean historicalSearch){
        if(!isPaid(o)||!validReceiptSource(o,historicalSearch))return;
        try{
            String message=liveReceiptText(o);
            Bitmap photo=receiptBitmap(message);
            ScrollView scroll=new ScrollView(this);ImageView image=new ImageView(this);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setImageBitmap(photo);scroll.addView(image,new ScrollView.LayoutParams(-1,-2));
            AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("Receipt preview · "+paperSizeLabel()+" roll").setView(scroll).setNegativeButton("Close",null).setPositiveButton("Print",(a,b)->{if(validReceiptSource(o,historicalSearch))print(message);});
            builder.setNeutralButton("↓ Photo",null);
            AlertDialog dialog=builder.show();
            {
                Button download=dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
                download.setContentDescription("Download receipt photo (JPG)");
                download.setOnClickListener(v->{if(validReceiptSource(o,historicalSearch))saveReceiptPhoto(o,photo);});
            }
        }catch(Exception e){toast("Receipt unavailable: order amounts or items could not be verified.");}
    }
    void downloadLivePhoto(JSONObject o,boolean historicalSearch){
        if(!validReceiptSource(o,historicalSearch))return;
        try{saveReceiptPhoto(o,receiptBitmap(liveReceiptText(o)));}catch(Exception e){toast("Receipt unavailable: verify order amounts and items.");}
    }
    void saveReceiptPhoto(JSONObject o,Bitmap photo){
        String number=first(o,"receipt_number","order_number").replaceAll("[^A-Za-z0-9._-]","_");
        if(number.length()>80)number=number.substring(0,80);
        saveReceiptPhotoNamed((isPaid(o)&&!liveStatus(o).equals("cancelled")?"TeaKap-Receipt-":"TeaKap-Order-")+number+".jpg",photo);
    }
    void saveReceiptPhotoNamed(String filename,Bitmap photo){
        if(savingReceiptPhoto||pendingReceiptPhoto!=null){toast("A receipt download is already in progress.");return;}
        if(Build.VERSION.SDK_INT>=29){
            savingReceiptPhoto=true;
            new Thread(()->{
                android.net.Uri uri=null;
                try{
                    ContentValues values=new ContentValues();
                    values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,filename);
                    values.put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
                    values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/Tea Kap");
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING,1);
                    uri=getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
                    if(uri==null)throw new IOException("Could not create photo");
                    writeReceiptJpeg(uri,photo);
                    ContentValues ready=new ContentValues();
                    ready.put(android.provider.MediaStore.Images.Media.IS_PENDING,0);
                    if(getContentResolver().update(uri,ready,null,null)!=1)throw new IOException("Could not publish photo");
                    runOnUiThread(()->{savingReceiptPhoto=false;toast("Receipt saved to Gallery / Tea Kap (JPG).");});
                }catch(Exception e){
                    if(uri!=null)try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}
                    runOnUiThread(()->{savingReceiptPhoto=false;toast("Receipt download failed. Please try again.");});
                }
            },"TeaKap-receipt-photo").start();
        }else{
            Intent save=new Intent(Intent.ACTION_CREATE_DOCUMENT);
            save.addCategory(Intent.CATEGORY_OPENABLE);save.setType("image/jpeg");
            save.putExtra(Intent.EXTRA_TITLE,filename);
            pendingReceiptPhoto=photo;pendingReceiptToken=cloudToken;
            try{startActivityForResult(save,SAVE_RECEIPT_JPG);}
            catch(ActivityNotFoundException e){pendingReceiptPhoto=null;pendingReceiptToken="";toast("No file-saving application available.");}
        }
    }
    void writeReceiptJpeg(android.net.Uri uri,Bitmap photo)throws IOException{
        try(OutputStream out=getContentResolver().openOutputStream(uri,"w")){
            if(out==null||!photo.compress(Bitmap.CompressFormat.JPEG,95,out))throw new IOException("Could not write JPG");
            out.flush();
        }
    }
    void finishReceiptPhoto(int result,Intent data){
        Bitmap photo=pendingReceiptPhoto;String token=pendingReceiptToken;
        pendingReceiptPhoto=null;pendingReceiptToken="";
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        if(photo==null||token.isEmpty()||!token.equals(DeviceSession.load(this).optString("token"))){
            toast("Reopen the receipt to download it again.");return;
        }
        android.net.Uri uri=data.getData();savingReceiptPhoto=true;
        new Thread(()->{
            try{writeReceiptJpeg(uri,photo);runOnUiThread(()->{savingReceiptPhoto=false;toast("Receipt photo saved (JPG).");});}
            catch(Exception e){runOnUiThread(()->{savingReceiptPhoto=false;toast("Receipt download failed. Please try again.");});}
        },"TeaKap-receipt-photo").start();
    }

    // A copy never calls create_order, update_order_status or confirm_payment.
    // It is an independent local order summary, not a recorded payment.
    static final String COPY_KEY="teakap_local_copies_v1";
    boolean copySessionValid(String token){
        return !token.isEmpty()&&token.equals(cloudToken)&&token.equals(DeviceSession.load(this).optString("token"));
    }
    void askCopyPin(JSONObject order){
        if(!copySessionValid(cloudToken)){toast("Reconnect this device first.");return;}
        final String token=cloudToken,id=first(order,"id","order_id");
        LinearLayout body=vertical();body.setPadding(dp(20),dp(12),dp(20),dp(12));
        label(body,"Enter an existing Staff or Owner PIN to copy the order. The original order will not change.",14,INK,false);
        EditText pin=new EditText(this);pin.setHint("Enter PIN");
        pin.setSingleLine(true);pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(16)});add(body,pin);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Security PIN").setView(body).setNegativeButton("Cancel",null).setPositiveButton("Confirm",null).create();
        d.setOnDismissListener(x->pin.setText(""));
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            final String value=pin.getText().toString();
            if(value.isEmpty()){pin.setError("Enter Staff or Owner PIN");return;}
            pin.setText("");d.getButton(-1).setEnabled(false);pin.setEnabled(false);
            new Thread(()->{
                try{
                    JSONObject reply=cloudCall(cloudKey,new JSONObject().put("action","android_copy_order").put("token",token).put("order_id",id).put("pin",value));
                    JSONObject original=reply.getJSONObject("order");JSONArray menu=reply.getJSONArray("menu");
                    runOnUiThread(()->{
                        if(isDestroyed()||!d.isShowing())return;
                        if(!copySessionValid(token)){d.dismiss();toast("Device authorization changed.");return;}
                        d.dismiss();showCopyCheckout(original,menu,token);
                    });
                }catch(Exception e){runOnUiThread(()->{
                    if(isDestroyed()||!d.isShowing())return;
                    d.getButton(-1).setEnabled(true);pin.setEnabled(true);
                    String m=e.getMessage();
                    pin.setError(m!=null&&(m.startsWith("Incorrect")||m.contains("five minutes"))?m:"Could not authorize copy. Check PIN and connection.");
                });}
            },"TeaKap-copy-pin").start();
        }));d.show();
    }
    JSONArray copyOptions(JSONObject item){
        Object raw=item.opt("selected_options");
        if(raw instanceof JSONArray)return (JSONArray)raw;
        if(raw instanceof String)try{return new JSONArray((String)raw);}catch(Exception ignored){}
        return new JSONArray();
    }
    JSONObject menuProduct(JSONArray menu,String id){
        if(id.isEmpty())return null;
        for(int i=0;i<menu.length();i++){JSONObject p=menu.optJSONObject(i);if(p!=null&&id.equals(first(p,"id")))return p;}
        return null;
    }
    long copyCents(String raw)throws Exception{
        BigDecimal n=new BigDecimal(raw.trim());
        if(n.signum()<0||n.compareTo(new BigDecimal("999999"))>0)throw new Exception("Invalid amount");
        return n.movePointRight(2).longValueExact();
    }
    String copyAmount(long cents){return BigDecimal.valueOf(cents,2).toPlainString();}
    int copyQuantity(JSONObject item){return item.optInt("quantity",1);}
    long copySubtotal(ArrayList<JSONObject> items)throws Exception{
        long sum=0;
        for(JSONObject item:items){
            int q=copyQuantity(item);if(q<1||q>100)throw new Exception("Invalid quantity");
            sum=Math.addExact(sum,Math.multiplyExact(copyCents(first(item,"unit_price")),q));
        }
        return sum;
    }
    EditText copyField(LinearLayout body,String title,String value,int inputType){
        label(body,title,13,GRAY,true);EditText e=new EditText(this);e.setTextSize(15);e.setInputType(inputType);e.setText(value);add(body,e);gap(body,6);return e;
    }
    void showCopyCheckout(JSONObject original,JSONArray menu,String token){
        final ArrayList<JSONObject> items=new ArrayList<>();
        JSONArray source=original.optJSONArray("items");
        try{
            if(source!=null)for(int i=0;i<source.length();i++){
                JSONObject item=new JSONObject(source.getJSONObject(i).toString());
                copyCents(first(item,"unit_price"));items.add(item);
            }
        }catch(Exception e){toast("Original item prices could not be verified.");return;}
        LinearLayout body=vertical();body.setPadding(dp(18),dp(10),dp(18),dp(10));
        label(body,"Copied from order "+display(original,"order_number"),14,GRAY,true);
        label(body,"Local order summary. Changes do not update live orders, payments or sales.",14,GRAY,false);gap(body,12);
        EditText name=copyField(body,"Customer name",first(original,"customer_name"),android.text.InputType.TYPE_CLASS_TEXT);
        EditText mobile=copyField(body,"Mobile number",first(original,"mobile_number"),android.text.InputType.TYPE_CLASS_PHONE);
        CheckBox pickup=new CheckBox(this);pickup.setText("Walk-in (Self Pickup)");pickup.setChecked(isSelfPickup(original));add(body,pickup);
        EditText address=copyField(body,"Delivery address",isSelfPickup(original)?"":first(original,"delivery_address"),android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        EditText latitude=copyField(body,"GPS latitude (optional)",first(original,"gps_latitude"),android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText longitude=copyField(body,"GPS longitude (optional)",first(original,"gps_longitude"),android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        Runnable toggleLocation=()->{boolean delivery=!pickup.isChecked();address.setEnabled(delivery);latitude.setEnabled(delivery);longitude.setEnabled(delivery);};
        pickup.setOnCheckedChangeListener((v,b)->toggleLocation.run());toggleLocation.run();
        btn(body,"Open Google Maps",()->{
            if(pickup.isChecked()){toast("This is a self-pickup order.");return;}
            String lat=latitude.getText().toString().trim(),lon=longitude.getText().toString().trim();
            String dest=!lat.isEmpty()&&!lon.isEmpty()?lat+", "+lon:address.getText().toString().trim();
            if(dest.isEmpty()){toast("No address or GPS location.");return;}
            try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query="+android.net.Uri.encode(dest))));}catch(Exception e){toast("No map application available.");}
        },false);
        btn(body,"Copy Address",()->{
            String a=address.getText().toString().trim();
            if(pickup.isChecked())a="Walk-in (Self Pickup)";
            else if(a.isEmpty())a=latitude.getText().toString().trim()+", "+longitude.getText().toString().trim();
            android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(cm!=null){cm.setPrimaryClip(ClipData.newPlainText("Address",a));toast("Address copied");}
        },false);
        EditText email=copyField(body,"Email (optional)",first(original,"email"),android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        gap(body,8);label(body,"Order items",20,INK,true);
        LinearLayout list=vertical();add(body,list);
        String[] methodValues={"GCash","Maya","Cash","COD"};
        String[] methodLabels={"GCash","Maya","Cash Walk-in (Self Pick up)","Cash on Delivery"};
        Spinner payment=new Spinner(this);
        ArrayAdapter<String> payments=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,methodLabels);payment.setAdapter(payments);
        int method=Arrays.asList(methodValues).indexOf(first(original,"payment_method"));payment.setSelection(Math.max(0,method));
        final long[] fee={0};try{fee[0]=copyCents(first(original,"delivery_fee"));}catch(Exception ignored){}
        TextView totals=text("",18,INK,true);
        Runnable updateTotal=()->{try{long subtotal=copySubtotal(items);totals.setText("Subtotal: "+money(subtotal)+"\nDelivery fee: "+money(fee[0])+"\nTotal: "+money(Math.addExact(subtotal,fee[0])));}catch(Exception e){totals.setText("Check item amounts.");}};
        Runnable[] redraw=new Runnable[1];
        redraw[0]=()->{
            list.removeAllViews();
            if(items.isEmpty())label(list,"No items. Add a menu item to continue.",14,GRAY,false);
            for(int i=0;i<items.size();i++){
                final int index=i;JSONObject item=items.get(i);
                LinearLayout card=vertical();card.setPadding(dp(12),dp(10),dp(12),dp(10));card.setBackground(bg(0xfff2f6f3,12));
                label(card,display(item,"product_name","name"),17,INK,true);
                for(String choice:readableOrderOptions(item))label(card,choice,13,INK,false);
                JSONObject product=menuProduct(menu,first(item,"product_id"));
                if(product==null)label(card,"Unavailable / removed from current menu",13,0xffa34700,true);
                LinearLayout controls=row();
                Button minus=button("−",()->{int q=copyQuantity(item);if(q>1)try{item.put("quantity",q-1);redraw[0].run();}catch(Exception ignored){}},false);
                Button plus=button("+",()->{int q=copyQuantity(item);if(q<100)try{item.put("quantity",q+1);redraw[0].run();}catch(Exception ignored){}},false);
                controls.addView(minus,new LinearLayout.LayoutParams(dp(48),-2));TextView qty=text(String.valueOf(copyQuantity(item)),16,INK,true);qty.setGravity(Gravity.CENTER);controls.addView(qty,new LinearLayout.LayoutParams(dp(42),-2));controls.addView(plus,new LinearLayout.LayoutParams(dp(48),-2));
                TextView amount=text("",16,INK,true);try{amount.setText(money(Math.multiplyExact(copyCents(first(item,"unit_price")),copyQuantity(item))));}catch(Exception e){amount.setText("Check price");}
                amount.setGravity(Gravity.END);controls.addView(amount,new LinearLayout.LayoutParams(0,-2,1));add(card,controls);
                if(product!=null)btn(card,"Edit Item / Options",()->editCopyItem(product,item,updated->{items.set(index,updated);redraw[0].run();}),false);
                btn(card,"Delete Item",()->{items.remove(index);redraw[0].run();},false);add(list,card);gap(list,8);
            }updateTotal.run();
        };
        btn(body,"+ Add Item",()->{
            if(items.size()>=50){toast("Maximum 50 item lines.");return;}
            chooseCopyProduct(menu,p->editCopyItem(p,null,updated->{items.add(updated);redraw[0].run();}));
        },true);
        label(body,"Payment method",15,INK,true);add(body,payment);gap(body,8);
        btn(body,"Add / Edit Delivery Fee (optional)",()->{
            LinearLayout f=vertical();f.setPadding(dp(20),dp(10),dp(20),dp(10));
            EditText e=copyField(f,"Delivery fee (₱)",copyAmount(fee[0]),android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
            AlertDialog fd=new AlertDialog.Builder(this).setTitle("Delivery fee").setView(f).setNegativeButton("Cancel",null).setNeutralButton("Zero",(a,b)->{fee[0]=0;updateTotal.run();}).setPositiveButton("Save",null).create();
            fd.setOnShowListener(v->fd.getButton(-1).setOnClickListener(w->{try{String raw=e.getText().toString().trim();fee[0]=raw.isEmpty()?0:copyCents(raw);updateTotal.run();fd.dismiss();}catch(Exception ex){e.setError("Enter a valid non-negative amount.");}}));fd.show();
        },false);
        add(body,totals);redraw[0].run();gap(body,8);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Copy Order (Demo)").setView(scroll).setNegativeButton("Cancel",(a,b)->{}).setPositiveButton("Checkout",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            if(!copySessionValid(token)){d.dismiss();toast("Device authorization changed.");return;}
            if(items.isEmpty()){toast("Add at least one item.");return;}
            try{
                String lat=latitude.getText().toString().trim(),lon=longitude.getText().toString().trim();
                if(!pickup.isChecked()&&(!lat.isEmpty()||!lon.isEmpty())){
                    if(lat.isEmpty()||lon.isEmpty()||Math.abs(new BigDecimal(lat).doubleValue())>90||Math.abs(new BigDecimal(lon).doubleValue())>180){toast("Enter valid GPS latitude and longitude, or leave both blank.");return;}
                }
                long subtotal=copySubtotal(items),total=Math.addExact(subtotal,fee[0]);
                JSONArray snapshot=new JSONArray();for(JSONObject item:items)snapshot.put(new JSONObject(item.toString()));
                JSONObject completed=new JSONObject().put("copy_id",UUID.randomUUID().toString()).put("source_order",first(original,"order_number"))
                    .put("created_ms",System.currentTimeMillis()).put("customer_name",name.getText().toString().trim()).put("mobile_number",mobile.getText().toString().trim())
                    .put("delivery_address",pickup.isChecked()?"Walk-in (Self Pickup)":address.getText().toString().trim()).put("gps_latitude",pickup.isChecked()?"":lat).put("gps_longitude",pickup.isChecked()?"":lon)
                    .put("email",email.getText().toString().trim()).put("payment_method",methodValues[payment.getSelectedItemPosition()]).put("delivery_fee",copyAmount(fee[0])).put("subtotal",copyAmount(subtotal)).put("total",copyAmount(total)).put("items",snapshot);
                String message=copyReceiptText(completed);
                ScrollView preview=new ScrollView(this);ImageView image=new ImageView(this);image.setAdjustViewBounds(true);image.setImageBitmap(receiptBitmap(message));preview.addView(image,new ScrollView.LayoutParams(-1,-2));
                AlertDialog review=new AlertDialog.Builder(this).setTitle("Preview Order").setView(preview).setNegativeButton("Back",null).setPositiveButton("Complete Demo Order",null).create();
                review.setOnShowListener(y->review.getButton(-1).setOnClickListener(w->{
                    if(!copySessionValid(token)){review.dismiss();d.dismiss();toast("Device authorization changed.");return;}
                    try{saveCompletedCopy(completed);review.dismiss();d.dismiss();screen="Orders";tab=3;render();toast("Copied order completed. Live sales unchanged.");showCopyDetails(completed);}
                    catch(Exception e){toast("Could not save copied order. Please try again.");}
                }));review.show();
            }catch(Exception e){toast("Check quantities, amounts and GPS details.");}
        }));d.show();
    }
    interface CopySelection{void chosen(JSONObject value);}
    void chooseCopyProduct(JSONArray menu,CopySelection callback){
        ArrayList<JSONObject> products=new ArrayList<>();TreeSet<String> categories=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(int i=0;i<menu.length();i++){JSONObject p=menu.optJSONObject(i);if(p!=null){products.add(p);categories.add(display(p,"category"));}}
        if(products.isEmpty()){toast("No available menu items.");return;}
        ArrayList<String> names=new ArrayList<>();names.add("All categories");names.addAll(categories);
        LinearLayout body=vertical();body.setPadding(dp(16),dp(8),dp(16),dp(8));
        Spinner category=new Spinner(this);category.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));add(body,category);
        EditText search=copyField(body,"Find product","",android.text.InputType.TYPE_CLASS_TEXT);
        LinearLayout results=vertical();ScrollView scroll=new ScrollView(this);scroll.addView(results);body.addView(scroll,new LinearLayout.LayoutParams(-1,dp(350)));
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Add Menu Item").setView(body).setNegativeButton("Cancel",null).create();
        Runnable refresh=()->{results.removeAllViews();String selected=String.valueOf(category.getSelectedItem()),q=search.getText().toString().trim().toLowerCase(Locale.ROOT);for(JSONObject p:products){
            if(!selected.equals("All categories")&&!selected.equalsIgnoreCase(display(p,"category")))continue;
            if(!display(p,"name").toLowerCase(Locale.ROOT).contains(q))continue;
            btn(results,display(p,"name")+" · "+peso(p,"price"),()->{d.dismiss();callback.chosen(p);},false);
        }};
        category.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int i,long id){refresh.run();}});
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence x,int a,int c,int f){}public void onTextChanged(CharSequence x,int a,int b,int c){refresh.run();}public void afterTextChanged(android.text.Editable x){}});
        d.show();refresh.run();
    }
    static class CopyOptionControl{
        JSONObject group,option;NumberPicker count;CheckBox check;
        int quantity(){return count==null?(check.isChecked()?1:0):count.getValue();}
    }
    void editCopyItem(JSONObject product,JSONObject old,CopySelection callback){
        LinearLayout body=vertical();body.setPadding(dp(16),dp(10),dp(16),dp(10));
        label(body,display(product,"name")+" · "+peso(product,"price"),19,INK,true);
        if(old!=null)label(body,"Saving this edit uses current menu prices and options.",13,GRAY,false);
        EditText qty=copyField(body,"Quantity",old==null?"1":String.valueOf(copyQuantity(old)),android.text.InputType.TYPE_CLASS_NUMBER);
        HashMap<String,Integer> selected=new HashMap<>();
        if(old!=null){JSONArray oldChoices=copyOptions(old);for(int i=0;i<oldChoices.length();i++){JSONObject c=oldChoices.optJSONObject(i);if(c!=null){String id=first(c,"option_id","id");selected.put(id,selected.containsKey(id)?selected.get(id)+1:1);}}}
        JSONArray groups=product.optJSONArray("groups");if(groups==null){toast("Menu options could not be loaded.");return;}
        ArrayList<CopyOptionControl> controls=new ArrayList<>();
        for(int i=0;i<groups.length();i++){
            JSONObject g=groups.optJSONObject(i);if(g==null)continue;
            int max=Math.max(1,Math.min(1000,g.optInt("maximum",1)));boolean repeat=g.optBoolean("repeat",false);
            label(body,display(g,"name")+(g.optBoolean("required")?" (Required)":" (Optional)")+" · Max "+max,16,INK,true);
            JSONArray choices=g.optJSONArray("options");if(choices==null)continue;
            for(int j=0;j<choices.length();j++){
                JSONObject o=choices.optJSONObject(j);if(o==null)continue;
                CopyOptionControl c=new CopyOptionControl();c.group=g;c.option=o;
                String id=first(o,"id");int n=selected.containsKey(id)?selected.get(id):0;
                String title=display(o,"name");try{long amount=copyCents(first(o,"price"));title+=amount==0?" — Free":" (+"+money(amount)+")";}catch(Exception ignored){}
                if(repeat){
                    LinearLayout line=row();TextView t=text(title,14,INK,false);line.addView(t,new LinearLayout.LayoutParams(0,-2,1));
                    c.count=new NumberPicker(this);c.count.setMinValue(0);c.count.setMaxValue(max);c.count.setValue(Math.min(n,max));line.addView(c.count,new LinearLayout.LayoutParams(dp(75),dp(100)));add(body,line);
                }else{
                    c.check=new CheckBox(this);c.check.setText(title);c.check.setChecked(n>0);add(body,c.check);
                    if(max==1)c.check.setOnCheckedChangeListener((v,checked)->{if(checked)for(CopyOptionControl peer:controls)if(peer!=c&&peer.group==g&&peer.check!=null)peer.check.setChecked(false);});
                }controls.add(c);
            }gap(body,6);
        }
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(old==null?"Add Item":"Edit Item").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            try{
                int quantity=Integer.parseInt(qty.getText().toString().trim());if(quantity<1||quantity>100){qty.setError("Enter 1 to 100");return;}
                long unit=copyCents(first(product,"price"));JSONArray options=new JSONArray();StringBuilder sugar=new StringBuilder();
                for(int i=0;i<groups.length();i++){
                    JSONObject g=groups.optJSONObject(i);if(g==null)continue;int count=0;
                    for(CopyOptionControl c:controls)if(c.group==g){if(c.count!=null)c.count.clearFocus();count+=c.quantity();}
                    if((g.optBoolean("required")&&count==0)||count>g.optInt("maximum",1)){toast("Check required choices and maximum for "+display(g,"name"));return;}
                    for(CopyOptionControl c:controls)if(c.group==g){int n=c.quantity();long extra=copyCents(first(c.option,"price"));for(int j=0;j<n;j++){
                        unit=Math.addExact(unit,extra);
                        options.put(new JSONObject().put("option_id",first(c.option,"id")).put("group",first(g,"name")).put("name",first(c.option,"name")).put("extra_price",copyAmount(extra)));
                        if("Sugar Level".equalsIgnoreCase(first(g,"name"))){if(sugar.length()>0)sugar.append(", ");sugar.append(first(c.option,"name"));}
                    }}
                }
                if(options.length()>1000||unit>99999900L){toast("Too many options or invalid price.");return;}
                JSONObject item=new JSONObject().put("product_id",first(product,"id")).put("product_name",first(product,"name")).put("quantity",quantity).put("unit_price",copyAmount(unit)).put("selected_options",options).put("sugar_level",sugar.toString());
                d.dismiss();callback.chosen(item);
            }catch(Exception e){toast("Check the quantity and menu prices.");}
        }));d.show();
    }
    javax.crypto.SecretKey copyStorageKey(boolean create)throws Exception{
        java.security.KeyStore ks=java.security.KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(COPY_KEY))return (javax.crypto.SecretKey)ks.getKey(COPY_KEY,null);
        if(!create)throw new IOException("Local copy key unavailable");
        javax.crypto.KeyGenerator g=javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new android.security.keystore.KeyGenParameterSpec.Builder(COPY_KEY,android.security.keystore.KeyProperties.PURPOSE_ENCRYPT|android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).build());return g.generateKey();
    }
    android.util.AtomicFile copyStore(){return new android.util.AtomicFile(new File(getNoBackupFilesDir(),"completed_copies.enc"));}
    JSONArray readCompletedCopies()throws Exception{
        android.util.AtomicFile f=copyStore();if(!f.getBaseFile().exists()&&!new File(f.getBaseFile().getPath()+".bak").exists())return new JSONArray();
        JSONObject sealed=new JSONObject(new String(f.readFully(),StandardCharsets.UTF_8));
        javax.crypto.Cipher cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE,copyStorageKey(false),new javax.crypto.spec.GCMParameterSpec(128,android.util.Base64.decode(sealed.getString("iv"),android.util.Base64.NO_WRAP)));
        return new JSONArray(new String(cipher.doFinal(android.util.Base64.decode(sealed.getString("data"),android.util.Base64.NO_WRAP)),StandardCharsets.UTF_8));
    }
    void saveCompletedCopy(JSONObject order)throws Exception{
        JSONArray all=readCompletedCopies();all.put(order);writeCompletedCopies(all);
    }
    void writeCompletedCopies(JSONArray all)throws Exception{
        byte[] plain=all.toString().getBytes(StandardCharsets.UTF_8);
        if(plain.length>8*1024*1024)throw new IOException("Local copies storage full");
        javax.crypto.Cipher cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,copyStorageKey(true));
        byte[] encrypted=cipher.doFinal(plain);
        JSONObject sealed=new JSONObject().put("iv",android.util.Base64.encodeToString(cipher.getIV(),android.util.Base64.NO_WRAP)).put("data",android.util.Base64.encodeToString(encrypted,android.util.Base64.NO_WRAP));
        android.util.AtomicFile f=copyStore();FileOutputStream out=f.startWrite();
        try{out.write(sealed.toString().getBytes(StandardCharsets.UTF_8));f.finishWrite(out);}catch(Exception e){f.failWrite(out);throw e;}
    }
    boolean showCompletedCopies(boolean searched){
        boolean found=false;
        try{JSONArray all=readCompletedCopies();
            for(int i=all.length()-1;i>=0;i--){
                JSONObject o=all.optJSONObject(i);if(o==null)continue;
                Date date=new Date(o.optLong("created_ms"));
                if(searched){String day=historyDate(date,"yyyy-MM-dd");if(day.compareTo(historyFrom)<0||day.compareTo(historyTo)>=0)continue;}
                if(!found){label(content,"Local copied orders (not included in sales)",15,GRAY,true);gap(content,8);}
                found=true;LinearLayout card=vertical();card.setPadding(dp(16),dp(12),dp(16),dp(12));card.setBackground(bg(0xfffff4df,14));
                label(card,"Copy Order (Demo)",18,INK,true);
                label(card,"Original order "+display(o,"source_order")+" · "+historyDate(date,"MMM d, yyyy h:mm a"),13,GRAY,false);
                label(card,display(o,"customer_name")+" · "+peso(o,"total"),16,INK,true);
                label(card,paymentLabel(o)+" · Completed copy",14,GRAY,false);
                btn(card,"View Order",()->showCopyDetails(o),false);add(content,card);gap(content,12);
            }
        }catch(Exception e){label(content,"Local copied orders could not be loaded.",13,GRAY,false);}
        return found;
    }
    String copyReceiptText(JSONObject o)throws Exception{
        String id=first(o,"copy_id");if(id.length()<8)throw new Exception("Invalid local order");
        StringBuilder b=new StringBuilder("TEAKAP MILKTEA BAR CO.\n5309 Malipajo St. Ninabel Subdivision\nDau, Mabalacat, Pampanga\n--------------------------------\nOrder #: "+(first(o,"source_order").isEmpty()?id.substring(0,8):first(o,"source_order"))+"\nDate: "+historyDate(new Date(o.optLong("created_ms")),"MMM d, yyyy h:mm a")+"\nStore 📞#: 0946-400-3539\nCustomer: "+display(o,"customer_name")+"\nContact: "+display(o,"mobile_number")+"\n");
        if(!isSelfPickup(o))b.append("Delivery Address:\n").append(display(o,"delivery_address")).append("\n");
        long total=exactCents(o,"total"),subtotal=exactCents(o,"subtotal"),fee=exactCents(o,"delivery_fee");
        b.append("--------------------------------\nTOP TOTAL: ").append(money(total)).append("\nTotal\n--------------------------------\n");
        JSONArray items=o.getJSONArray("items");long sum=0;
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);int qty=copyQuantity(item);long unit=exactCents(item,"unit_price"),line=Math.multiplyExact(qty,unit);sum=Math.addExact(sum,line);
            b.append(display(item,"product_name")).append("\n");
            for(String choice:readableOrderOptions(item))b.append("  ").append(choice).append("\n");
            b.append(qty).append(" x ").append(money(unit)).append("   ").append(money(line)).append("\n");
        }
        if(sum!=subtotal||Math.addExact(subtotal,fee)!=total)throw new Exception("Invalid totals");
        return b.append("--------------------------------\nSubtotal: ").append(money(subtotal)).append("\n").append(fee>0?"Delivery Fee: "+money(fee)+"\n":"").append("TOTAL: ").append(money(total)).append("\nPayment method: ").append(receiptPaymentLabel(o)).append("\n--------------------------------\nThank you po!\n").toString();
    }
    void showCopyDetails(JSONObject o){
        if(!copySessionValid(cloudToken)){toast("Reconnect this device first.");return;}
        LinearLayout body=vertical();body.setPadding(dp(18),dp(10),dp(18),dp(10));
        label(body,"Original order "+display(o,"source_order"),14,GRAY,true);
        label(body,"Customer: "+display(o,"customer_name")+"\nContact: "+display(o,"mobile_number")+"\nAddress: "+display(o,"delivery_address")+"\nEmail: "+display(o,"email")+"\nPayment: "+paymentLabel(o),15,INK,false);
        String lat=first(o,"gps_latitude"),lon=first(o,"gps_longitude");
        if(!lat.isEmpty()&&!lon.isEmpty()){
            label(body,"GPS: "+lat+", "+lon,14,GRAY,false);
            btn(body,"Open Google Maps",()->{try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query="+android.net.Uri.encode(lat+", "+lon))));}catch(Exception e){toast("No map application available.");}},false);
        }
        JSONArray items=o.optJSONArray("items");if(items!=null)for(int i=0;i<items.length();i++){JSONObject item=items.optJSONObject(i);if(item==null)continue;gap(body,8);label(body,copyQuantity(item)+" × "+display(item,"product_name")+" · "+peso(item,"unit_price"),15,INK,true);for(String choice:readableOrderOptions(item))label(body,choice,13,INK,false);}
        gap(body,8);label(body,"Subtotal: "+peso(o,"subtotal")+"\nDelivery fee: "+peso(o,"delivery_fee")+"\nTotal: "+peso(o,"total"),18,INK,true);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog details=new AlertDialog.Builder(this).setTitle("Copy Order (Demo)").setView(scroll).setNegativeButton("Close",null).create();
        btn(body,"Add / Edit Delivery Fee (optional)",()->editCompletedCopyFee(o,details),false);
        btn(body,"Receipt Preview / Print",()->showCopyReceipt(o),false);
        btn(body,"Download Receipt Photo (JPG)",()->downloadCopyPhoto(o),false);
        details.show();
    }
    void editCompletedCopyFee(JSONObject o,AlertDialog details){
        final String token=cloudToken;
        if(!copySessionValid(token)){toast("Reconnect this device first.");return;}
        LinearLayout form=vertical();form.setPadding(dp(20),dp(10),dp(20),dp(10));
        label(form,"Optional for delivery and walk-in. Only this copied order changes.",14,GRAY,false);
        EditText fee=copyField(form,"Delivery fee (₱)",first(o,"delivery_fee"),android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Delivery fee").setView(form).setNegativeButton("Cancel",null).setNeutralButton("Zero",null).setPositiveButton("Save",null).create();
        Runnable save=()->{
            if(!copySessionValid(token)){d.dismiss();toast("Device authorization changed.");return;}
            try{
                String raw=fee.getText().toString().trim();long amount=raw.isEmpty()?0:copyCents(raw);
                JSONArray all=readCompletedCopies();String id=first(o,"copy_id");JSONObject updated=null;
                for(int i=0;i<all.length();i++){
                    JSONObject row=all.optJSONObject(i);
                    if(row==null||!id.equals(first(row,"copy_id")))continue;
                    long previous=exactCents(row,"delivery_fee"),subtotal=exactCents(row,"subtotal");
                    if(previous!=exactCents(o,"delivery_fee")){d.dismiss();details.dismiss();render();showCopyDetails(row);toast("Copy changed. Review current fee.");return;}
                    updated=new JSONObject(row.toString());
                    if(previous!=amount){
                        JSONArray audit=updated.optJSONArray("fee_changes");if(audit==null)audit=new JSONArray();
                        audit.put(new JSONObject().put("time_ms",System.currentTimeMillis()).put("previous_fee",copyAmount(previous)).put("new_fee",copyAmount(amount)));
                        updated.put("fee_changes",audit).put("delivery_fee",copyAmount(amount)).put("total",copyAmount(Math.addExact(subtotal,amount)));
                        all.put(i,updated);writeCompletedCopies(all);
                    }
                    break;
                }
                if(updated==null){toast("Copied order not found.");return;}
                d.dismiss();details.dismiss();render();showCopyDetails(updated);toast("Copied fee updated. Original sales unchanged.");
            }catch(Exception e){fee.setError("Enter a valid fee, or try saving again.");}
        };
        d.setOnShowListener(v->{d.getButton(-1).setOnClickListener(w->save.run());d.getButton(-3).setOnClickListener(w->{fee.setText("0");save.run();});});
        d.show();
    }
    void downloadCopyPhoto(JSONObject o){
        if(!copySessionValid(cloudToken))return;
        try{saveReceiptPhotoNamed("TeaKap-Order-"+first(o,"copy_id")+".jpg",receiptBitmap(copyReceiptText(o)));}
        catch(Exception e){toast("Order summary unavailable.");}
    }
    void showCopyReceipt(JSONObject o){
        if(!copySessionValid(cloudToken))return;
        final String token=cloudToken;
        try{
            String message=copyReceiptText(o);Bitmap photo=receiptBitmap(message);
            ScrollView scroll=new ScrollView(this);ImageView image=new ImageView(this);image.setAdjustViewBounds(true);image.setImageBitmap(photo);scroll.addView(image,new ScrollView.LayoutParams(-1,-2));
            AlertDialog d=new AlertDialog.Builder(this).setTitle("Receipt Preview").setView(scroll).setNeutralButton("↓ Photo",null).setNegativeButton("Close",null).setPositiveButton("Print",(a,b)->{if(copySessionValid(token))print(message);}).show();
            d.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v->{if(copySessionValid(token))saveReceiptPhotoNamed("TeaKap-Order-"+first(o,"copy_id")+".jpg",photo);});
        }catch(Exception e){toast("Order summary unavailable.");}
    }

    void loadLiveSales(String period){
        if(!liveMode||cloudToken.isEmpty()||!cloudFresh){toast("Connect website first.");return;}
        if(cloudBusy){toast("Website request in progress. Try again.");return;}
        final int epoch=cloudEpoch;final String k=cloudKey,t=cloudToken;cloudBusy=true;
        new Thread(()->{
            try{
                JSONArray rows=cloudCall(k,new JSONObject().put("action","sales_report").put("token",t).put("period",period.equals("monthly")?"month":"day")).getJSONArray("data");
                runOnUiThread(()->{
                    if(isDestroyed()||epoch!=cloudEpoch)return;cloudBusy=false;
                    if(!screen.equals("Sales"))return;
                    LinearLayout body=vertical();body.setPadding(dp(18),dp(12),dp(18),dp(12));
                    if(rows.length()==0)label(body,"No sales records returned.",15,GRAY,false);
                    for(int i=0;i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row==null)continue;label(body,display(row,"report_date","date","period"),16,INK,true);label(body,"Total sales: "+peso(row,"total_sales")+"\nOrders: "+display(row,"total_orders")+"\nDelivery fees: "+peso(row,"delivery_fees"),15,INK,false);gap(body,10);}
                    ScrollView scroll=new ScrollView(this);scroll.addView(body);new AlertDialog.Builder(this).setTitle(period.equals("daily")?"Daily sales":"Monthly sales").setView(scroll).setNegativeButton("Close",null).show();
                });
            }catch(Exception e){runOnUiThread(()->{if(isDestroyed()||epoch!=cloudEpoch)return;cloudBusy=false;toast("Sales report unavailable. Use owner website to verify.");});}
        }).start();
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
    @Override public void onCreate(Bundle b){super.onCreate(b);prefs=getSharedPreferences("teakap_demo",MODE_PRIVATE);volume=prefs.getInt("volume",80);silent=prefs.getBoolean("silent",false);vibrate=prefs.getBoolean("vibrate",true);printer=prefs.getString("printer","");liveMode=true;cloudKey=DeviceSession.PUBLIC_KEY;JSONObject saved=DeviceSession.load(this);cloudToken=saved.optString("token");cloudRole=saved.optString("role");cloudMessage=cloudToken.isEmpty()?"Device authorization required":"Connecting…";prefs.edit().remove("live_mode").remove("cloud_anon_key").apply();setVolumeControlStream(AudioManager.STREAM_ALARM);getWindow().setStatusBarColor(WHITE);getWindow().setNavigationBarColor(WHITE);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);render();}
    @Override public void onDestroy(){chatSupport.destroy();cloudEpoch++;cloudToken="";handler.removeCallbacksAndMessages(null);stopTone();super.onDestroy();}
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
        if(request==ChatSupport.PICK_PHOTO){chatSupport.photoResult(result,data);return;}
        if(request==SAVE_RECEIPT_JPG){finishReceiptPhoto(result,data);return;}
        if(request==SAVE_PAYMENT_PROOF){finishPaymentProof(result,data);return;}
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
        LinearLayout head=row();head.setPadding(dp(16),dp(12),dp(16),dp(8));ImageView logo=new ImageView(this);logo.setImageResource(com.teakap.orders.R.drawable.teakap_leaf);head.addView(logo,new LinearLayout.LayoutParams(dp(44),dp(44)));TextView title=text("Tea Kap",25,INK,true);head.addView(title,new LinearLayout.LayoutParams(0,-2,1));head.addView(chatSupport.header(),new LinearLayout.LayoutParams(-2,-2));head.addView(text(cloudFresh?"LIVE":"OFFLINE",12,GRAY,true));add(root,head);
        TextView statusLabel=text(cloudMessage,12,GRAY,false);statusLabel.setPadding(dp(16),0,dp(16),dp(8));add(root,statusLabel);
        if(screen.equals("Orders")){LinearLayout tabs=row();for(int i=0;i<states.length;i++){final int n=i;LinearLayout item=vertical();FrameLayout tabLabel=new FrameLayout(this);TextView t=text(liveMode&&i==2?"Ready":states[i],13,tab==i?GREEN:GRAY,true);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(17),0,dp(10));tabLabel.addView(t,new FrameLayout.LayoutParams(-1,-2));int count=0;if(liveMode){for(int j=0;j<liveOrders.length();j++){JSONObject o=liveOrders.optJSONObject(j);if(o!=null&&liveTab(o)==i)count++;}}else for(Order o:orders)if(o.status==i)count++;if(i<2&&count>0){TextView number=text(count>99?"99+":String.valueOf(count),10,WHITE,true);number.setGravity(Gravity.CENTER);number.setIncludeFontPadding(false);number.setBackground(bg(0xffe53935,12));number.setMinWidth(dp(19));number.setPadding(dp(4),0,dp(4),0);FrameLayout.LayoutParams badgeParams=new FrameLayout.LayoutParams(-2,dp(19),Gravity.TOP|Gravity.RIGHT);badgeParams.topMargin=dp(1);badgeParams.rightMargin=dp(3);tabLabel.addView(number,badgeParams);tabLabel.setContentDescription(states[i]+", "+count+" orders");}add(item,tabLabel);View line=new View(this);line.setBackgroundColor(tab==i?GREEN:0xffe7ebe8);item.addView(line,new LinearLayout.LayoutParams(-1,dp(3)));item.setOnClickListener(v->{tab=n;render();});tabs.addView(item,new LinearLayout.LayoutParams(0,-2,1));}add(root,tabs);}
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
    String receiptText(Order o){SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US);f.setTimeZone(TimeZone.getTimeZone("Asia/Manila"));return "TEAKAP MILKTEA BAR CO.\n5309 Malipajo St. Ninabel Subdivision\nDau, Mabalacat, Pampanga\n--------------------------------\nReceipt No.: "+code(o)+"\nDate: "+f.format(new Date(o.created))+"\nStore 📞#: 0946-400-3539\nCustomer: Sample Customer\nContact: 09XX XXX XXXX\nDelivery Address:\nSample address, Mabalacat\n--------------------------------\nTOP TOTAL: "+money(o.total())+"\nTotal\n--------------------------------\nStrawberry & Cream\n1 x 90.00                 90.00\nB1G1 Milktea + CC\n1 x 150.00               150.00\nSiomai\n1 x 50.00                 50.00\nFrench Fries\n1 x 60.00                 60.00\n--------------------------------\nSubtotal: "+money(o.subtotal)+"\n"+(o.fee>0?"Delivery Fee: "+money(o.fee)+"\n":"")+"TOTAL: "+money(o.total())+"\nPayment: Cash on Delivery\n--------------------------------\nThank you po!\nSAMPLE RECEIPT - DEMO ONLY\n";}
    void receipt(Order o){ScrollView s=new ScrollView(this);ImageView t=new ImageView(this);t.setAdjustViewBounds(true);t.setScaleType(ImageView.ScaleType.FIT_CENTER);t.setImageBitmap(receiptBitmap(receiptText(o)));s.addView(t,new ScrollView.LayoutParams(-1,-2));new AlertDialog.Builder(this).setTitle("Receipt preview · "+paperSizeLabel()+" roll").setView(s).setNegativeButton("Close",null).setPositiveButton("Print",(a,b)->print(receiptText(o))).show();}
    void showSales(){if(liveMode){label(content,"Live sales reports",22,INK,true);label(content,"Verified reports from the website database",14,GRAY,false);gap(content,12);btn(content,"Daily sales",()->loadLiveSales("daily"),true);btn(content,"Monthly sales",()->loadLiveSales("monthly"),false);return;}long total=0;int count=0;for(Order o:orders)if(o.status==3&&o.paid){total+=o.total();count++;}label(content,"Sales (demo)",24,INK,true);gap(content,16);label(content,"Today's completed orders",15,GRAY,false);label(content,money(total),32,GREEN,true);label(content,count+" completed paid orders",15,GRAY,false);gap(content,20);label(content,"This month (demo session)",15,GRAY,false);label(content,money(total),24,GREEN,true);}
    void showHistory(){if(liveMode){showLiveOrders(true);return;}label(content,"Completed orders",22,INK,true);gap(content,12);boolean any=false;for(Order o:orders)if(o.status==3){any=true;orderCard(o);}if(!any)label(content,"No completed orders.",15,GRAY,false);}
    void showSettings(){label(content,"Settings",24,INK,true);gap(content,18);label(content,"Background alarms",18,INK,true);gap(content,8);label(content,backgroundBatteryAllowed()?"Battery access: Unrestricted":"Battery access: Restricted — allow background alarms",14,backgroundBatteryAllowed()?GREEN:GRAY,true);boolean notif=Build.VERSION.SDK_INT<24||getSystemService(NotificationManager.class).areNotificationsEnabled();label(content,notif?"Notifications: Allowed":"Notifications: Blocked",14,notif?GREEN:GRAY,true);long polled=OrderAlarmService.lastSuccessfulPoll;label(content,OrderAlarmService.monitoring&&polled>0&&SystemClock.elapsedRealtime()-polled<30000?"Order monitor: Active • connected":cloudToken.isEmpty()?"Order monitor: Device authorization needed":"Order monitor: Connecting or interrupted",14,GRAY,false);if(!backgroundBatteryAllowed()||!notif)btn(content,"Allow missing alarm permissions",()->allowBackgroundAlarms(),true);else label(content,"Background alarms start automatically. No manual activation needed.",14,GREEN,true);gap(content,18);label(content,"Notification sound",18,INK,true);gap(content,8);TextView level=text("Alarm volume: "+(silent?0:volume)+"%",16,INK,true);add(content,level);SeekBar seek=new SeekBar(this);seek.setMax(100);seek.setProgress(volume);seek.setEnabled(!silent);add(content,seek);seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}public void onProgressChanged(SeekBar s,int p,boolean from){if(from){volume=p;prefs.edit().putInt("volume",p).apply();level.setText("Alarm volume: "+p+"%");changeAlarmVolume(p);}}});Switch mute=new Switch(this);mute.setText("Silent mode");mute.setChecked(silent);add(content,mute);mute.setOnCheckedChangeListener((b,v)->{silent=v;prefs.edit().putBoolean("silent",v).apply();seek.setEnabled(!v);level.setText("Alarm volume: "+(v?0:volume)+"%");stopTone();});gap(content,8);Switch vib=new Switch(this);vib.setText("Vibration");vib.setChecked(vibrate);add(content,vib);vib.setOnCheckedChangeListener((b,v)->{vibrate=v;prefs.edit().putBoolean("vibrate",v).apply();});gap(content,12);label(content,"Alarm Sound Upload",16,INK,true);label(content,"Current sound: "+alarmSoundName(),14,GRAY,false);gap(content,8);btn(content,"Upload MP3",()->chooseAlarmMp3(),true);if(alarmFile().isFile())btn(content,"Restore Default Sound",()->restoreDefaultAlarm(),false);label(content,"MP3 files up to 20 MB. Saved on this device.",12,GRAY,false);gap(content,8);gap(content,14);label(content,"Bluetooth printer",18,INK,true);label(content,printer.isEmpty()?"No printer selected":"Selected device: "+printer+" · "+paperSizeLabel(),14,GRAY,false);gap(content,8);btn(content,"Select Paired Printer",()->choosePrinter(),false);addPaperSizeSetting(content);addPrintSizeSlider(content);}
    boolean bluetoothPermission(){if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},19);return false;}return true;}
    void choosePrinter(){if(!bluetoothPermission())return;BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();if(a==null||!a.isEnabled()){toast("Enable Bluetooth and pair your printer in Android settings first.");return;}ArrayList<BluetoothDevice> ds=new ArrayList<>(a.getBondedDevices());if(ds.isEmpty()){toast("Pair your printer in Android Bluetooth settings first.");return;}String[] labels=new String[ds.size()];for(int i=0;i<ds.size();i++)labels[i]=ds.get(i).getName()+"\n"+ds.get(i).getAddress();new AlertDialog.Builder(this).setTitle("Select paired printer").setItems(labels,(d,i)->confirmPrinter(ds.get(i))).show();}
    void confirmPrinter(BluetoothDevice device){
        final String address=device.getAddress();
        final int[] selected={savedPaperSize(address)==80?1:0};
        String name=device.getName();
        new AlertDialog.Builder(this).setTitle("Save "+(name==null?"Bluetooth Printer":name)+" · Paper Size")
            .setSingleChoiceItems(new String[]{"57 mm","80 mm"},selected[0],(dialog,index)->selected[0]=index)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Save Printer",(dialog,which)->{
                int mm=selected[0]==1?80:57;
                prefs.edit().putString("printer",address).putInt("receipt_paper_mm",mm).putInt("receipt_paper_mm_"+address,mm).apply();
                printer=address;render();toast((name==null?address:name)+" saved · "+mm+" mm");
            }).show();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==19&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)choosePrinter();if(r==20){notificationRequestInFlight=false;scheduleAlarmSetup();}}
    void print(String message){if(!bluetoothPermission())return;if(printer.isEmpty()){toast("Select a paired printer in Settings first.");return;}String address=printer;final int width=receiptWidth(),textSize=printSize();new Thread(()->{try{BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();if(a==null||!a.isEnabled())throw new IOException("Bluetooth disabled");BluetoothDevice device=a.getRemoteDevice(address);UUID spp=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");try(BluetoothSocket socket=device.createRfcommSocketToServiceRecord(spp)){socket.connect();OutputStream stream=socket.getOutputStream();stream.write(new byte[]{27,64});stream.write(raster(message,width,textSize));stream.write(new byte[]{10,10,10});stream.flush();}runOnUiThread(()->toast("Print data sent. Check printer output."));}catch(Exception e){runOnUiThread(()->toast("Print failed: "+e.getMessage()));}}).start();}
    int savedPaperSize(String address){
        int fallback=address.equals(printer)?prefs.getInt("receipt_paper_mm",57):57;
        return prefs.getInt("receipt_paper_mm_"+address,fallback)==80?80:57;
    }
    int paperSizeMm(){return printer.isEmpty()?(prefs.getInt("receipt_paper_mm",57)==80?80:57):savedPaperSize(printer);}
    String paperSizeLabel(){return paperSizeMm()==80?"80 mm":"57 mm";}
    int receiptWidth(){return paperSizeMm()==80?576:384;}
    void addPaperSizeSetting(LinearLayout parent){
        gap(parent,10);
        label(parent,"Printer Paper Size",16,INK,true);
        RadioGroup choices=new RadioGroup(this);choices.setOrientation(RadioGroup.VERTICAL);
        RadioButton narrow=new RadioButton(this);narrow.setId(View.generateViewId());narrow.setText("57 mm (384 dots)");choices.addView(narrow);
        RadioButton wide=new RadioButton(this);wide.setId(View.generateViewId());wide.setText("80 mm (576 dots)");choices.addView(wide);
        choices.check(paperSizeMm()==80?wide.getId():narrow.getId());add(parent,choices);
        label(parent,"Choose the paper size that matches your Bluetooth printer. Saved for this printer.",12,GRAY,false);
        choices.setOnCheckedChangeListener((group,id)->{if(id==wide.getId()||id==narrow.getId()){int mm=id==wide.getId()?80:57;android.content.SharedPreferences.Editor edit=prefs.edit().putInt("receipt_paper_mm",mm);if(!printer.isEmpty())edit.putInt("receipt_paper_mm_"+printer,mm);edit.apply();}});
    }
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
    Bitmap receiptBitmap(String message){return receiptBitmap(message,receiptWidth(),printSize());}
    Bitmap receiptBitmap(String message,int width,int size){
        final int margin=8,usable=width-2*margin;
        ArrayList<String> lines=new ArrayList<>();ArrayList<Integer> styles=new ArrayList<>();
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);
        String[] original=message.split("\n",-1);
        for(int i=0;i<original.length;i++){
            String line=original[i];if(i==original.length-1&&line.isEmpty())continue;
            if(line.matches("-{8,}")){lines.add("");styles.add(3);continue;}
            int style=i==0?1:(i==1||i==2)?6:line.startsWith("TOP TOTAL: ")?5:line.startsWith("TOTAL: ")?2:line.equals("Total")?6:0;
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
        BitmapFactory.Options logoOptions=new BitmapFactory.Options();logoOptions.inScaled=false;
        Bitmap follow=BitmapFactory.decodeResource(getResources(),R.drawable.receipt_follow,logoOptions);
        if(follow==null)throw new IllegalStateException("Receipt graphic unavailable");
        int footerWidth=Math.min(usable,follow.getWidth()),footerHeight=Math.max(1,Math.round((float)follow.getHeight()*footerWidth/follow.getWidth()));
        h+=footerHeight+12;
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
        int footerX=(width-footerWidth)/2;
        canvas.drawBitmap(follow,null,new Rect(footerX,y+6,footerX+footerWidth,y+6+footerHeight),null);
        follow.recycle();
        return bitmap;
    }
    byte[] raster(String message,int paperWidth,int textSize)throws IOException{
        Bitmap b=receiptBitmap(message,paperWidth,textSize);int width=b.getWidth(),h=b.getHeight(),bytes=width/8;
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int start=0;start<h;start+=128){int n=Math.min(128,h-start);out.write(new byte[]{29,118,48,0,(byte)bytes,0,(byte)(n&255),(byte)(n>>8)});for(int y=start;y<start+n;y++)for(int x=0;x<width;x+=8){int v=0;for(int k=0;k<8;k++)if(Color.red(b.getPixel(x+k,y))<160)v|=128>>k;out.write(v);}}
        b.recycle();return out.toByteArray();
    }
}
