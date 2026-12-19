package com.teakap.orders;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Private staff support inbox. The device's existing encrypted, revocable session is reused. */
final class ChatSupport {
    static final int PICK_PHOTO=45;
    static final String OPEN_EXTRA="open_teakap_chat";
    private static final String URL_CHAT="https://jfmxqokkzyrthtpxgakl.supabase.co/functions/v1/teakap-chat";
    private static final int GREEN=0xff008f55, INK=0xff17251e, GRAY=0xff65716b, WHITE=0xffffffff, BLUE=0xff0878d8, RED=0xffd92d3d;
    private final MainActivity activity;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private LinearLayout body, list;
    private ScrollView scroll;
    private TextView badge,status,attachment,details;
    private EditText message;
    private Button send;
    private String session="",thread="",mode="",version="",pendingId="";
    private JSONObject photo, pendingPayload;
    private boolean active=false,loading=false,sending=false,importing=false;
    private int revision=0;
    ChatSupport(MainActivity a){activity=a;}

    static final class ApiException extends IOException {
        final int status;
        ApiException(int status,String text){super(text);this.status=status;}
    }
    static JSONObject request(String token,String action,JSONObject args)throws Exception{
        if(token==null||token.isEmpty())throw new ApiException(401,"Device authorization required.");
        JSONObject body=new JSONObject(args==null?"{}":args.toString());
        body.put("action",action).put("token",token);
        HttpsURLConnection c=(HttpsURLConnection)new URL(URL_CHAT).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(9000);c.setReadTimeout(12000);
            c.setRequestMethod("POST");c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json");
            c.setRequestProperty("apikey",DeviceSession.PUBLIC_KEY);
            c.setRequestProperty("Authorization","Bearer "+DeviceSession.PUBLIC_KEY);
            byte[] data=body.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try(OutputStream out=c.getOutputStream()){out.write(data);}
            int code=c.getResponseCode();
            InputStream input=code>=200&&code<300?c.getInputStream():c.getErrorStream();
            ByteArrayOutputStream result=new ByteArrayOutputStream();
            if(input!=null)try(InputStream in=input){byte[] bytes=new byte[8192];int n;while((n=in.read(bytes))!=-1){if(result.size()+n>2*1024*1024)throw new IOException("Chat response too large.");result.write(bytes,0,n);}}
            JSONObject json;
            try{json=new JSONObject(result.toString("UTF-8"));}catch(Exception e){throw new ApiException(code,"Chat connection unavailable.");}
            if(code<200||code>=300||!json.optBoolean("success",false))throw new ApiException(code,json.optString("error","Chat request failed."));
            return json;
        }finally{c.disconnect();}
    }
    private int dp(float value){return (int)(activity.getResources().getDisplayMetrics().density*value+.5f);}
    private GradientDrawable bg(int color,int rad){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(rad));return d;}
    private LinearLayout col(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(activity);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private TextView text(String s,int size,int color,boolean bold){TextView v=new TextView(activity);v.setText(s);v.setTextColor(color);v.setTextSize(size);if(bold)v.setTypeface(null,Typeface.BOLD);return v;}
    private Button button(String title,Runnable click){Button b=new Button(activity);b.setText(title);b.setAllCaps(false);b.setTextColor(GREEN);b.setOnClickListener(v->click.run());return b;}
    private void toast(String s){Toast.makeText(activity,s,Toast.LENGTH_SHORT).show();}
    private String currentToken(){return DeviceSession.load(activity).optString("token");}
    private boolean valid(String token){return !activity.isDestroyed()&&!token.isEmpty()&&token.equals(currentToken());}
    private boolean same(int stamp,String token){return stamp==revision&&valid(token)&&dialog!=null&&dialog.isShowing();}
    private boolean owner(){return "owner".equals(DeviceSession.load(activity).optString("role"));}

    private View headsetIcon(){
        return new View(activity){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c){super.onDraw(c);c.save();c.scale(getWidth()/24f,getHeight()/24f);
                p.setColor(GREEN);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.8f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
                c.drawArc(3,2,21,20,180,180,false,p);c.drawLine(3,11,3,15,p);c.drawLine(21,11,21,16,p);
                c.drawRoundRect(3,10,8,17,2,2,p);c.drawRoundRect(16,10,21,17,2,2,p);c.drawArc(12,13,21,22,0,90,false,p);c.drawLine(12,22,14,22,p);c.restore();
            }
        };
    }
    View orderButton(JSONObject order){
        final String orderId=activity.first(order,"id","order_id");
        final String number=activity.first(order,"order_number");
        final String mobile=activity.first(order,"mobile_number","customer_phone");
        final String name=activity.first(order,"customer_name");
        FrameLayout frame=new FrameLayout(activity);
        frame.setBackground(bg(0xffe2f4e8,10));
        frame.addView(headsetIcon(),new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
        frame.setContentDescription("Chat with customer for order "+number);
        frame.setFocusable(true);frame.setClickable(true);
        frame.setOnClickListener(v->openOrder(orderId,number,mobile,name));
        return frame;
    }
    View header(){
        FrameLayout frame=new FrameLayout(activity);
        LinearLayout stack=col();stack.setGravity(Gravity.CENTER);stack.setPadding(dp(7),dp(2),dp(7),dp(2));
        View headset=headsetIcon();
        stack.addView(headset,new LinearLayout.LayoutParams(dp(24),dp(24)));
        TextView label=text("Chat Teakap",10,GREEN,true);label.setGravity(Gravity.CENTER);add(stack,label);
        frame.addView(stack,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        badge=text("",10,WHITE,true);badge.setGravity(Gravity.CENTER);badge.setBackground(bg(RED,12));badge.setPadding(dp(4),0,dp(4),0);badge.setMinWidth(dp(18));
        FrameLayout.LayoutParams bp=new FrameLayout.LayoutParams(-2,dp(18),Gravity.TOP|Gravity.RIGHT);frame.addView(badge,bp);
        frame.setContentDescription("Chat Teakap support inbox");frame.setOnClickListener(v->open());frame.setMinimumWidth(dp(76));updateBadge();return frame;
    }
    private void updateBadge(){if(badge==null)return;int n=Monitor.unread(currentToken());badge.setVisibility(n>0?View.VISIBLE:View.GONE);badge.setText(n>99?"99+":String.valueOf(n));}
    private final Runnable tick=new Runnable(){@Override public void run(){if(!active)return;updateBadge();if(dialog!=null&&dialog.isShowing()&&!valid(session)){dialog.dismiss();toast("Device authorization changed.");}else if(dialog!=null&&dialog.isShowing())refresh();handler.postDelayed(this,6500);}};
    void start(){active=true;handler.removeCallbacks(tick);handler.post(tick);openFromIntent();}
    void stop(){active=false;handler.removeCallbacks(tick);}
    void destroy(){stop();revision++;handler.removeCallbacksAndMessages(null);if(dialog!=null)dialog.dismiss();clearDraft();session="";}
    void openFromIntent(){Intent i=activity.getIntent();if(i!=null&&i.getBooleanExtra(OPEN_EXTRA,false)){i.removeExtra(OPEN_EXTRA);handler.post(this::open);}}
    void open(){if(openDialog())showInbox();}
    private boolean openDialog(){
        String token=currentToken();if(token.isEmpty()){toast("Authorize this Tea Kap device first.");return false;}
        if(dialog!=null&&dialog.isShowing()){if(!token.equals(session)){dialog.dismiss();toast("Device authorization changed. Reopen chat.");}return false;}
        session=token;thread="";mode="inbox";version="";revision++;clearDraft();
        body=col();body.setPadding(dp(15),dp(10),dp(15),dp(8));body.setFocusableInTouchMode(true);
        dialog=new AlertDialog.Builder(activity).setTitle("Chat Teakap").setView(body).setNegativeButton("Close",null).create();
        dialog.setOnDismissListener(d->{revision++;loading=false;sending=false;importing=false;clearDraft();session="";thread="";mode="";list=null;scroll=null;message=null;details=null;attachment=null;send=null;status=null;body=null;dialog=null;});
        dialog.show();
        configureInputWindow();
        Window w=dialog.getWindow();if(w!=null){w.setLayout((int)(activity.getResources().getDisplayMetrics().widthPixels*.96),WindowManager.LayoutParams.MATCH_PARENT);}
        return true;
    }
    // The current backend only returns order details after verifying the customer's
    // private history token. Never match a guest by their text, name or phone alone.
    static boolean matchesOrder(String number,String mobile,String name,String chatNumber,String chatMobile,String chatName){
        return !number.isEmpty()&&!mobile.isEmpty()&&!name.isEmpty()
            &&number.equals(chatNumber)&&mobile.trim().equals(chatMobile.trim())&&name.trim().equals(chatName.trim());
    }
    static boolean validUuid(String id){
        return id!=null&&id.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }
    // New server action: staff_order_open accepts only a real order UUID and must
    // return {order_id, thread_id, context} after authenticating a staff/owner session.
    // A matching order identity is required before opening the conversation.
    static boolean validOrderChat(String requested,String returned,String chatId){
        return validUuid(requested)&&validUuid(returned)&&requested.equalsIgnoreCase(returned)&&validUuid(chatId);
    }
    static boolean legacyOrderChatError(int code,String reason){
        return code==400&&("Select a conversation".equals(reason)||"Unknown action".equals(reason));
    }
    private void openOrder(String orderId,String number,String mobile,String name){
        if(!validUuid(orderId)||number.isEmpty()){toast("Verified order details unavailable for chat.");return;}
        if(openDialog())lookupOrder(orderId,number,mobile,name);
    }
    private void lookupOrder(String orderId,String number,String mobile,String name){
        prepare("order_lookup");thread="";clearDraft();dialog.setTitle("Chat Teakap · Order #"+number);
        add(body,text("Chat with "+(name.isEmpty()?"customer":name),17,INK,true));
        status=text("Opening order conversation…",14,GRAY,false);add(body,status);makeList();
        add(body,button("Refresh",()->{if(!loading)lookupOrder(orderId,number,mobile,name);}));
        final int stamp=revision;final String t=session;loading=true;
        new Thread(()->{try{
            try{
                JSONObject opened=request(t,"staff_order_open",new JSONObject().put("order_id",orderId)).getJSONObject("data");
                String returned=opened.optString("order_id",""),chatId=opened.optString("thread_id","");
                JSONObject ctx=opened.optJSONObject("context");
                if(!validOrderChat(orderId,returned,chatId)||ctx==null||!number.equals(activity.first(ctx,"order_number")))throw new IOException("Unverified conversation");
                handler.post(()->{if(same(stamp,t)){loading=false;showThread(chatId,ctx);}});
                return;
            }catch(ApiException e){
                // While the customer/SQL release is pending, retain existing chats.
                // Never fall back after an authorization, server, or order error.
                if(!legacyOrderChatError(e.status,e.getMessage())){
                    handler.post(()->{if(same(stamp,t)){loading=false;
                        status(e.status==401||e.status==403?"Device authorization required.":e.status==404?"No website chat access for this order.":"Unable to open order conversation. Tap Refresh.");
                    }});
                    return;
                }
            }
            JSONArray rows=request(t,"staff_inbox",null).getJSONArray("data");
            ArrayList<JSONObject> matches=new ArrayList<>();
            for(int i=0;i<rows.length();i++){
                JSONObject item=rows.optJSONObject(i);if(item==null)continue;
                JSONObject ctx=item.optJSONObject("context");String id=item.optString("id","");
                if(ctx==null||!id.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))continue;
                if(matchesOrder(number,mobile,name,activity.first(ctx,"order_number"),activity.first(ctx,"mobile_number"),activity.first(ctx,"customer_name")))matches.add(item);
            }
            handler.post(()->{
                if(!same(stamp,t))return;loading=false;
                if(matches.size()==1){JSONObject item=matches.get(0);showThread(item.optString("id"),item.optJSONObject("context"));return;}
                list.removeAllViews();
                if(matches.isEmpty()){
                    status("Staff-first chat is awaiting the website and chat server update.");
                    add(list,text("Existing conversations still work. Once the remaining update is published, you can start a conversation directly from this order without waiting for the customer.",14,GRAY,false));
                    return;
                }
                status("Select this order's conversation:");
                for(JSONObject item:matches){
                    String id=item.optString("id");JSONObject ctx=item.optJSONObject("context");
                    LinearLayout card=col();card.setPadding(dp(12),dp(10),dp(12),dp(10));card.setBackground(bg(0xfff1f6f3,10));
                    add(card,text(item.optString("preview","Conversation"),15,INK,true));
                    add(card,text("Last message: "+formatTime(item.optString("last_message_at")),12,GRAY,false));
                    if(item.optInt("unread")>0)add(card,text(item.optInt("unread")+" unread",12,GREEN,true));
                    card.setOnClickListener(v->showThread(id,ctx));card.setFocusable(true);
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);list.addView(card,lp);
                }
            });
        }catch(Exception e){handler.post(()->{if(same(stamp,t)){loading=false;status("Unable to check chats. Tap Refresh.");}});}},"TeaKap-order-chat").start();
    }
    // AlertDialog initially receives an empty body, so Android may set
    // ALT_FOCUSABLE_IM before our dynamic EditTexts are attached.
    private void configureInputWindow(){
        if(dialog==null)return;
        Window w=dialog.getWindow();if(w==null)return;
        w.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            |WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            |WindowManager.LayoutParams.FLAG_SECURE);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            |WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED);
    }
    private void bindKeyboard(EditText field){
        field.setFocusable(true);field.setFocusableInTouchMode(true);
        field.setShowSoftInputOnFocus(true);
        field.setOnClickListener(v->{
            configureInputWindow();
            field.requestFocus();
            field.post(()->{
                if(dialog==null||!dialog.isShowing()||!field.isAttachedToWindow()||!field.hasFocus())return;
                InputMethodManager imm=(InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if(imm!=null)imm.showSoftInput(field,InputMethodManager.SHOW_IMPLICIT);
            });
        });
    }
    private void prepare(String next){
        if(dialog!=null){
            View focused=dialog.getCurrentFocus();
            if(focused!=null){
                InputMethodManager imm=(InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if(imm!=null)imm.hideSoftInputFromWindow(focused.getWindowToken(),0);
                focused.clearFocus();
            }
        }
        revision++;loading=false;sending=false;importing=false;mode=next;version="";
        if(body!=null){body.removeAllViews();body.requestFocus();}
        configureInputWindow();
    }
    private void makeList(){
        scroll=new ScrollView(activity);scroll.setFillViewport(false);list=col();scroll.addView(list);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    }
    private void status(String s){if(status!=null)status.setText(s);}
    private void showInbox(){
        if(dialog==null)return;prepare("inbox");thread="";clearDraft();dialog.setTitle("Chat Teakap");
        LinearLayout controls=row();TextView title=text("Customer messages",17,INK,true);controls.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        controls.addView(button("Refresh",()->refresh()),new LinearLayout.LayoutParams(-2,-2));add(body,controls);
        if(mayEditQuickReplies())add(body,button("Edit automatic replies",this::showSettings));
        status=text("Loading chats…",12,GRAY,false);add(body,status);makeList();
        add(body,text("Chats expire 24 hours after the last message.",11,GRAY,false));refresh();
    }
    private String contextText(JSONObject c){
        if(c==null)return "Guest";
        StringBuilder b=new StringBuilder(c.optString("customer_name","Guest"));
        if(c.has("order_number")&&!c.isNull("order_number"))b.append("\nOrder #").append(c.optString("order_number"));
        append(b,"Mobile",c.optString("mobile_number",""));append(b,"Order status",c.optString("order_status",""));
        if(c.has("total")&&!c.isNull("total"))b.append("\nTotal: ₱").append(String.format(Locale.US,"%.2f",c.optDouble("total",0)));
        append(b,"Payment",c.optString("payment_status",""));append(b,"Method",c.optString("payment_method",""));return b.toString();
    }
    private static void append(StringBuilder b,String name,String value){if(value!=null&&!value.isEmpty()&&!value.equals("null"))b.append("\n").append(name).append(": ").append(value);}
    private void drawInbox(JSONArray rows){
        if(rows==null){status("Inbox unavailable.");return;}
        if(rows.toString().equals(version))return;version=rows.toString();list.removeAllViews();
        if(rows.length()==0){add(list,text("No active chats.",16,GRAY,false));return;}
        for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i);if(r==null)continue;String id=r.optString("id");JSONObject c=r.optJSONObject("context");int unread=r.optInt("unread");
            LinearLayout card=row();card.setPadding(dp(10),dp(10),dp(10),dp(10));card.setBackground(bg(0xfff1f6f3,10));
            LinearLayout left=col();add(left,text(c==null?"Guest":c.optString("customer_name","Guest"),16,INK,true));
            if(c!=null&&c.has("order_number"))add(left,text("Order #"+c.optString("order_number"),12,GREEN,true));
            add(left,text(r.optString("preview",""),14,GRAY,false));card.addView(left,new LinearLayout.LayoutParams(0,-2,1));
            if(unread>0){TextView b=text(unread>99?"99+":String.valueOf(unread),13,WHITE,true);b.setGravity(Gravity.CENTER);b.setPadding(dp(8),dp(3),dp(8),dp(3));b.setBackground(bg(RED,12));card.addView(b,new LinearLayout.LayoutParams(-2,-2));}
            card.setOnClickListener(v->showThread(id,c));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);list.addView(card,lp);
        }
    }
    private void showThread(String id,JSONObject c){
        if(dialog==null)return;prepare("thread");thread=id;clearDraft();dialog.setTitle("Chat Teakap");
        add(body,button("‹  Back to messages",this::showInbox));details=text(contextText(c),13,INK,false);details.setPadding(dp(7),dp(5),dp(7),dp(5));details.setBackground(bg(0xffedf6f0,8));add(body,details);
        status=text("Loading conversation…",12,GRAY,false);add(body,status);makeList();
        LinearLayout compose=row();message=new EditText(activity);message.setHint("Type a message");message.setTextSize(15);message.setMaxLines(3);message.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});message.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);bindKeyboard(message);
        message.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){pendingId="";pendingPayload=null;}public void afterTextChanged(Editable s){}});
        compose.addView(message,new LinearLayout.LayoutParams(0,-2,1));send=button("Send",this::sendMessage);compose.addView(send,new LinearLayout.LayoutParams(-2,-2));add(body,compose);
        LinearLayout photos=row();photos.addView(button("Attach photo",this::choosePhoto),new LinearLayout.LayoutParams(-2,-2));attachment=text("",12,GRAY,false);photos.addView(attachment,new LinearLayout.LayoutParams(0,-2,1));photos.addView(button("Remove",()->{if(!sending){photo=null;attachment.setText("");pendingPayload=null;pendingId="";}}),new LinearLayout.LayoutParams(-2,-2));add(body,photos);
        add(body,text("Messages and photos expire 24 hours after the last message.",11,GRAY,false));configureInputWindow();refresh();
    }
    private void drawThread(JSONObject data){
        if(data==null){status("Conversation unavailable.");return;}
        details.setText(contextText(data.optJSONObject("context")));JSONArray rows=data.optJSONArray("messages");if(rows==null)return;
        if(rows.length()==0)status("No messages yet. You can send the first message.");
        StringBuilder key=new StringBuilder();for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i);if(r!=null)key.append(r.optString("id")).append(',');}
        if(key.toString().equals(version))return;version=key.toString();list.removeAllViews();
        for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i);if(r==null)continue;String sender=r.optString("sender");boolean mine="staff".equals(sender),customer="customer".equals(sender);LinearLayout bubble=col();bubble.setPadding(dp(10),dp(8),dp(10),dp(6));bubble.setBackground(bg(customer?0xff0868c8:mine?0xff087b4c:0xffeef3f5,12));int fg=(mine||customer)?WHITE:INK;
            if(!r.optString("body").isEmpty())add(bubble,text(r.optString("body"),15,fg,false));
            if(!r.isNull("image_mime")&&r.has("image_mime")){Button view=button("View photo",()->{});view.setOnClickListener(v->loadPhoto(r.optString("id"),bubble,view));add(bubble,view);}
            add(bubble,text(("customer".equals(r.optString("sender"))?"Customer":mine?"Staff":"Automatic reply")+" · "+formatTime(r.optString("created_at")),10,customer?0xffe4f2ff:mine?0xffe1f7e9:GRAY,false));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);if(mine)lp.leftMargin=dp(38);else lp.rightMargin=dp(38);list.addView(bubble,lp);
        }
        scroll.post(()->{if(scroll!=null)scroll.fullScroll(View.FOCUS_DOWN);});
    }
    private String formatTime(String stamp){
        try{String value=stamp.replaceFirst("(\\.\\d+)", "").replace("Z","+00:00");java.text.SimpleDateFormat f=new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.US);Date d=f.parse(value);return new java.text.SimpleDateFormat("MMM d, h:mm a",Locale.getDefault()).format(d);}catch(Exception e){return "";}
    }
    private void refresh(){
        if(loading||sending||dialog==null||!dialog.isShowing()||"settings".equals(mode)||"order_lookup".equals(mode)||!valid(session))return;
        final int stamp=revision;final String t=session,id=thread,m=mode;loading=true;
        new Thread(()->{try{
            JSONObject args=new JSONObject();if("thread".equals(m))args.put("thread_id",id).put("mark_read",true);
            JSONObject result=request(t,"thread".equals(m)?"staff_get":"staff_inbox",args);
            handler.post(()->{if(!same(stamp,t))return;loading=false;status("");if("thread".equals(m))drawThread(result.optJSONObject("data"));else drawInbox(result.optJSONArray("data"));updateBadge();});
        }catch(Exception e){handler.post(()->{if(!same(stamp,t))return;loading=false;if(e instanceof ApiException&&((ApiException)e).status==404){showInbox();status("This conversation has expired.");}else status("Unable to load chats. Try Refresh.");});}},"TeaKap-chat-refresh").start();
    }
    private void choosePhoto(){if(sending||importing)return;Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);try{activity.startActivityForResult(i,PICK_PHOTO);}catch(Exception e){toast("No photo picker available.");}}
    void photoResult(int code,Intent data){
        if(code!=Activity.RESULT_OK||data==null||data.getData()==null||dialog==null||!mode.equals("thread")||sending)return;
        final Uri uri=data.getData();final int stamp=revision;final String t=session;importing=true;attachment.setText("Preparing photo…");
        new Thread(()->{try{JSONObject p=compressPhoto(uri);handler.post(()->{if(!same(stamp,t))return;importing=false;photo=p;pendingId="";pendingPayload=null;attachment.setText("Photo attached");});}catch(Exception e){handler.post(()->{if(!same(stamp,t))return;importing=false;attachment.setText(photo!=null?"Photo attached":"");toast("Choose a smaller JPG, PNG or WebP photo.");});}},"TeaKap-chat-photo").start();
    }
    private JSONObject compressPhoto(Uri uri)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new IOException("Invalid image");
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
        try(InputStream in=activity.getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}
        if(o.outWidth<=0||o.outHeight<=0||(long)o.outWidth*o.outHeight>100000000L)throw new IOException("Invalid image");
        int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>1600)sample*=2;
        o=new BitmapFactory.Options();o.inSampleSize=sample;Bitmap raw;
        try(InputStream in=activity.getContentResolver().openInputStream(uri)){raw=BitmapFactory.decodeStream(in,null,o);}
        if(raw==null)throw new IOException("Invalid image");
        Bitmap bmp=raw;try{
            float scale=Math.min(1f,1280f/Math.max(raw.getWidth(),raw.getHeight()));if(scale<1)bmp=Bitmap.createScaledBitmap(raw,Math.max(1,Math.round(raw.getWidth()*scale)),Math.max(1,Math.round(raw.getHeight()*scale)),true);
            for(int quality=85;quality>=25;quality-=10){ByteArrayOutputStream out=new ByteArrayOutputStream();if(!bmp.compress(Bitmap.CompressFormat.JPEG,quality,out))break;byte[] bytes=out.toByteArray();if(bytes.length<=524288)return new JSONObject().put("mime","image/jpeg").put("base64",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP));}
            throw new IOException("Photo too large");
        }finally{if(bmp!=raw)bmp.recycle();raw.recycle();}
    }
    private void loadPhoto(String id,LinearLayout bubble,Button view){
        final int stamp=revision;final String t=session,tid=thread;view.setEnabled(false);view.setText("Loading photo…");
        new Thread(()->{try{JSONObject data=request(t,"staff_image",new JSONObject().put("thread_id",tid).put("message_id",id)).getJSONObject("data");byte[] bytes=android.util.Base64.decode(data.getString("image_base64"),android.util.Base64.DEFAULT);if(bytes.length>524288)throw new IOException("Photo too large");
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);if(opts.outWidth<=0||opts.outHeight<=0)throw new IOException("Invalid photo");int n=1;while(Math.max(opts.outWidth,opts.outHeight)/n>1600)n*=2;opts.inJustDecodeBounds=false;opts.inSampleSize=n;Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);if(bitmap==null)throw new IOException("Invalid photo");
            handler.post(()->{if(!same(stamp,t)||view.getParent()!=bubble){bitmap.recycle();return;}ImageView i=new ImageView(activity);i.setAdjustViewBounds(true);i.setMaxHeight(dp(400));i.setScaleType(ImageView.ScaleType.FIT_CENTER);i.setImageBitmap(bitmap);int index=bubble.indexOfChild(view);bubble.removeView(view);bubble.addView(i,index,new LinearLayout.LayoutParams(-1,-2));});
        }catch(Exception e){handler.post(()->{if(same(stamp,t)){view.setEnabled(true);view.setText("Retry photo");status("Unable to load photo.");}});}},"TeaKap-chat-view-photo").start();
    }
    private void clearDraft(){photo=null;pendingPayload=null;pendingId="";}
    private void sendMessage(){
        if(sending||importing||message==null||!valid(session))return;String bodyText=message.getText().toString().trim();if(bodyText.isEmpty()&&photo==null)return;
        final int stamp=revision;final String t=session,id=thread;final JSONObject payload;
        try{if(pendingPayload==null){pendingId=UUID.randomUUID().toString();pendingPayload=new JSONObject().put("thread_id",id).put("message_id",pendingId).put("body",bodyText).put("image",photo==null?JSONObject.NULL:photo);}payload=pendingPayload;}catch(Exception e){return;}
        sending=true;send.setEnabled(false);message.setEnabled(false);status("Sending…");
        new Thread(()->{try{request(t,"staff_send",payload);handler.post(()->{if(!same(stamp,t))return;sending=false;send.setEnabled(true);message.setEnabled(true);message.setText("");attachment.setText("");clearDraft();status("");refresh();});}
        catch(Exception e){handler.post(()->{if(!same(stamp,t))return;sending=false;send.setEnabled(true);message.setEnabled(true);if(e instanceof ApiException&&((ApiException)e).status==404){showInbox();status("This chat has expired.");}else status("Reply not confirmed. Tap Send to retry.");});}},"TeaKap-chat-send").start();
    }
    private EditText settingField(LinearLayout host,String name,int max){add(host,text(name,13,INK,true));EditText e=new EditText(activity);e.setTextSize(15);e.setMinLines(2);e.setMaxLines(7);e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});bindKeyboard(e);add(host,e);return e;}
    private static final int MAX_QUICK_REPLIES=8;
    private static final class QuickReplyFields {
        final LinearLayout card;
        final EditText question,response;
        final String id;
        QuickReplyFields(LinearLayout card,EditText question,EditText response,String id){this.card=card;this.question=question;this.response=response;this.id=id;}
    }
    private boolean mayEditQuickReplies(){
        String role=DeviceSession.load(activity).optString("role");
        return "owner".equals(role)||"staff".equals(role);
    }
    private void setEditorEnabled(View view,boolean enabled){
        view.setEnabled(enabled);
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)setEditorEnabled(group.getChildAt(i),enabled);
        }
    }
    private void updateQuickCount(TextView count,Button addQuick,List<QuickReplyFields> entries){
        count.setText("Quick replies ("+entries.size()+"/"+MAX_QUICK_REPLIES+")");
        addQuick.setEnabled(entries.size()<MAX_QUICK_REPLIES);
    }
    private interface QuickDeleteAction { void accept(QuickReplyFields entry); }
    private void addQuickReply(LinearLayout host,List<QuickReplyFields> entries,TextView count,Button addQuick,String label,String response,String id,QuickDeleteAction onDelete){
        if(entries.size()>=MAX_QUICK_REPLIES)return;
        LinearLayout card=col();
        card.setPadding(dp(12),dp(10),dp(12),dp(10));
        GradientDrawable background=bg(0xfff4f9f6,10);
        background.setStroke(dp(1),0xffd7e5dc);
        card.setBackground(background);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);
        cp.setMargins(0,dp(8),0,dp(6));
        host.addView(card,cp);
        LinearLayout top=row();
        top.addView(text("Quick reply",14,INK,true),new LinearLayout.LayoutParams(0,-2,1));
        Button remove=button("Delete",()->{});remove.setTextColor(RED);
        top.addView(remove,new LinearLayout.LayoutParams(-2,-2));add(card,top);
        EditText question=new EditText(activity);question.setTextSize(15);
        question.setSingleLine(true);question.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        question.setHint("e.g. Follow up my order");question.setText(label);bindKeyboard(question);add(card,question);
        EditText answer=settingField(card,"Automatic response",500);
        answer.setHint("Enter the message sent automatically");answer.setText(response);
        QuickReplyFields entry=new QuickReplyFields(card,question,answer,id);entries.add(entry);
        remove.setOnClickListener(v->onDelete.accept(entry));
        updateQuickCount(count,addQuick,entries);
    }
    private void showSettings(){
        if(dialog==null||!mayEditQuickReplies()||!valid(session))return;
        final String t=session;final int stamp=revision;
        showAccountPin("Enter the PIN used to log in to this account to edit automatic replies.",pinValue->{
            if(!same(stamp,t))return;
            status("Verifying PIN…");
            new Thread(()->{
                try{
                    JSONObject c=request(t,"staff_unlock_settings",new JSONObject().put("pin",pinValue)).getJSONObject("data");
                    handler.post(()->{if(same(stamp,t))showSettingsUnlocked(c);});
                }catch(Exception e){
                    final String reason=e instanceof ApiException?e.getMessage():"Unable to verify PIN. Check your connection.";
                    handler.post(()->{if(same(stamp,t)){status(reason);toast(reason);}});
                }
            },"TeaKap-chat-unlock-settings").start();
        });
    }
    private void showSettingsUnlocked(JSONObject configuration){
        if(dialog==null||!mayEditQuickReplies())return;
        final String[] editGrant={configuration.optString("edit_grant")};
        final long[] editExpiry={configuration.optLong("edit_expires_at",0)};
        if(editGrant[0].isEmpty()||editExpiry[0]<=0){toast("Unable to authorize the editor.");return;}
        final boolean editGeneral=owner();
        prepare("settings");dialog.setTitle("Automatic replies");
        add(body,button("‹  Back to messages",this::showInbox));
        status=text("Loading automatic replies…",12,GRAY,false);add(body,status);makeList();
        final LinearLayout editor=list;
        final ScrollView settingsScroll=scroll;
        EditText welcome=settingField(editor,"Welcome message",500),online=settingField(editor,"Online reply",500),offline=settingField(editor,"Offline reply",500);
        if(!editGeneral)add(editor,text("Welcome, online and offline replies can only be changed by the owner.",12,GRAY,false));
        TextView count=text("Quick replies (0/8)",15,INK,true);add(editor,count);
        add(editor,text("Set a question and its automatic response. Each Delete button requires your own login PIN.",12,GRAY,false));
        LinearLayout quickHost=col();add(editor,quickHost);
        List<QuickReplyFields> entries=new ArrayList<>();
        Set<String> savedIds=new HashSet<>();
        Map<String,String> approvedDeletes=new HashMap<>();
        long[] settingsVersion={-1};
        Button addQuick=button("+ Add quick reply",()->{});add(editor,addQuick);
        Button save=button("Save automatic replies",()->{});save.setEnabled(false);add(body,save);configureInputWindow();
        setEditorEnabled(editor,false);
        final String t=session;final int stamp=revision;
        QuickDeleteAction deleteReply=entry->{
            if(!same(stamp,t)||!mayEditQuickReplies()||!entries.contains(entry))return;
            showAccountPin("Enter the PIN used to log in to this account to delete this quick reply.",pinValue->{
                if(!same(stamp,t)||!entries.contains(entry))return;
                setEditorEnabled(editor,false);save.setEnabled(false);status("Verifying PIN…");
                new Thread(()->{
                    JSONObject approval=null;String error="";
                    try{
                        approval=request(t,"staff_authorize_quick_delete",new JSONObject().put("quick_reply_id",entry.id).put("quick_settings_version",settingsVersion[0]).put("pin",pinValue)).getJSONObject("data");
                        if(approval.optString("delete_grant").isEmpty()||approval.optString("edit_grant").isEmpty())throw new IOException("Missing deletion approval");
                    }catch(Exception e){approval=null;error=e instanceof ApiException?e.getMessage():"Unable to verify PIN. Try again.";}
                    final JSONObject verified=approval;final String reason=error;
                    handler.post(()->{
                        if(!same(stamp,t))return;
                        if(verified!=null){
                            // Only a verified PIN permits this row to leave the editor.
                            if(savedIds.contains(entry.id))approvedDeletes.put(entry.id,verified.optString("delete_grant"));
                            editGrant[0]=verified.optString("edit_grant");editExpiry[0]=verified.optLong("edit_expires_at",0);
                            entries.remove(entry);quickHost.removeView(entry.card);
                            status("Quick reply marked for deletion. Save to apply.");
                        }else{status(reason);toast(reason);}
                        setEditorEnabled(editor,true);welcome.setEnabled(editGeneral);online.setEnabled(editGeneral);offline.setEnabled(editGeneral);
                        updateQuickCount(count,addQuick,entries);save.setEnabled(settingsVersion[0]>=0);
                    });
                },"TeaKap-chat-delete-pin").start();
            });
        };
        addQuick.setOnClickListener(v->{
            addQuickReply(quickHost,entries,count,addQuick,"","",UUID.randomUUID().toString(),deleteReply);
            settingsScroll.post(()->{if(settingsScroll.isAttachedToWindow())settingsScroll.fullScroll(View.FOCUS_DOWN);});
        });
        JSONObject c=configuration;
        welcome.setText(c.optString("welcome"));online.setText(c.optString("online_reply"));offline.setText(c.optString("offline_reply"));
        JSONArray qLoaded=c.optJSONArray("quick_replies"),idsLoaded=c.optJSONArray("quick_reply_ids");JSONObject responsesLoaded=c.optJSONObject("quick_responses");
        settingsVersion[0]=c.optLong("quick_settings_version",-1);
        if(qLoaded==null||idsLoaded==null||idsLoaded.length()!=qLoaded.length()||settingsVersion[0]<0){status("Unable to load secure reply settings. Reopen settings.");return;}
        for(int i=0;i<qLoaded.length();i++){
            String label=qLoaded.optString(i),id=idsLoaded.optString(i);
            if(!validUuid(id)||!savedIds.add(id)){status("Unable to load secure reply settings.");return;}
            addQuickReply(quickHost,entries,count,addQuick,label,responsesLoaded==null?"":responsesLoaded.optString(label,""),id,deleteReply);
        }
        setEditorEnabled(editor,true);
        welcome.setEnabled(editGeneral);online.setEnabled(editGeneral);offline.setEnabled(editGeneral);
        updateQuickCount(count,addQuick,entries);status("");save.setEnabled(true);
        save.setOnClickListener(v->{
            if(!same(stamp,t)||!mayEditQuickReplies())return;
            JSONArray q=new JSONArray(),ids=new JSONArray();JSONObject responses=new JSONObject();Set<String> labels=new HashSet<>(),nextIds=new HashSet<>();
            try{
                for(QuickReplyFields entry:entries){
                    String label=entry.question.getText().toString().trim(),answer=entry.response.getText().toString().trim();
                    if(label.isEmpty()){status("Enter a question or delete the empty quick reply.");return;}
                    if(!labels.add(label)){status("Each quick reply must have a unique question.");return;}
                    q.put(label);ids.put(entry.id);nextIds.add(entry.id);if(!answer.isEmpty())responses.put(label,answer);
                }
                String w=welcome.getText().toString().trim(),on=online.getText().toString().trim(),off=offline.getText().toString().trim();
                if(editGeneral&&(w.isEmpty()||on.isEmpty()||off.isEmpty())){status("Enter all three general replies.");return;}
                JSONObject deletionGrants=new JSONObject();
                for(String id:savedIds)if(!nextIds.contains(id)){
                    String approval=approvedDeletes.get(id);
                    if(approval==null||approval.isEmpty()){status("Verify each deleted quick reply with your login PIN.");return;}
                    deletionGrants.put(id,approval);
                }
                final JSONObject args=new JSONObject().put("quick_replies",q).put("quick_responses",responses).put("quick_reply_ids",ids).put("quick_settings_version",settingsVersion[0]).put("delete_grants",deletionGrants);
                if(editGeneral)args.put("welcome",w).put("online_reply",on).put("offline_reply",off);
                final boolean renew=editGrant[0].isEmpty()||System.currentTimeMillis()>=editExpiry[0]-5000;
                PinAction submit=pinValue->{
                    if(!same(stamp,t)||!mayEditQuickReplies())return;
                    setEditorEnabled(editor,false);save.setEnabled(false);status("Saving…");
                    new Thread(()->{
                        String result;JSONObject saved=null,renewed=null;boolean grantRejected=false;
                        try{
                            String grant=editGrant[0];
                            if(renew){
                                renewed=request(t,"staff_unlock_settings",new JSONObject().put("pin",pinValue)).getJSONObject("data");
                                grant=renewed.optString("edit_grant");
                                if(grant.isEmpty())throw new IOException("No editor authorization");
                            }
                            JSONObject payload=new JSONObject(args.toString()).put("edit_grant",grant);
                            saved=request(t,"staff_quick_settings",payload).getJSONObject("data");
                            result="Automatic replies saved.";
                        }catch(Exception e){
                            result=e instanceof ApiException?e.getMessage():"Unable to save automatic replies. Try again.";
                            grantRejected=e instanceof ApiException&&((ApiException)e).status==403&&result.startsWith("Editor PIN authorization");
                        }
                        final String outcome=result;final JSONObject savedResult=saved,renewedResult=renewed;final boolean reauthorize=grantRejected;
                        handler.post(()->{
                            if(!same(stamp,t))return;
                            if(renewedResult!=null){
                                editGrant[0]=renewedResult.optString("edit_grant");editExpiry[0]=renewedResult.optLong("edit_expires_at",0);
                            }
                            if(reauthorize){editGrant[0]="";editExpiry[0]=0;}
                            if(savedResult!=null){
                                settingsVersion[0]=savedResult.optLong("quick_settings_version",-1);
                                savedIds.clear();savedIds.addAll(nextIds);approvedDeletes.clear();
                            }
                            setEditorEnabled(editor,true);welcome.setEnabled(editGeneral);online.setEnabled(editGeneral);offline.setEnabled(editGeneral);
                            updateQuickCount(count,addQuick,entries);status(outcome);save.setEnabled(settingsVersion[0]>=0);
                        });
                    },"TeaKap-chat-save-settings").start();
                };
                if(renew)showAccountPin("Your editor authorization expired. Enter your login PIN to save the changes.",submit);
                else submit.accept("");
            }catch(JSONException e){status("Unable to prepare automatic replies.");}
        });
    }

    private interface PinAction { void accept(String pin); }
    private void showAccountPin(String instruction,PinAction onConfirm){
        LinearLayout form=col();form.setPadding(dp(20),dp(10),dp(20),dp(4));
        add(form,text(instruction,14,INK,false));
        EditText pin=new EditText(activity);pin.setHint("Enter login PIN");
        pin.setSingleLine(true);
        pin.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(16)});add(form,pin);
        AlertDialog confirmation=new AlertDialog.Builder(activity).setTitle("Security PIN").setView(form)
            .setNegativeButton("Cancel",null).setPositiveButton("Confirm",null).create();
        confirmation.setOnDismissListener(d->pin.setText(""));
        confirmation.setOnShowListener(d->{
            confirmation.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                String value=pin.getText().toString();
                if(value.isEmpty()){pin.setError("Enter your login PIN");return;}
                pin.setText("");confirmation.dismiss();onConfirm.accept(value);
            });
            pin.requestFocus();
            if(confirmation.getWindow()!=null)confirmation.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        confirmation.show();
    }

    /** Runs alongside, not inside, the existing order alarm request loop. */
    static final class Monitor {
        private static final String CHANNEL="teakap_chat_messages_v1";
        private static final int NOTICE=217;
        private static volatile String countedToken="";
        private static volatile int unreadCount=0;
        private final Context context;
        private final Handler handler=new Handler(Looper.getMainLooper());
        private final Map<String,Integer> previous=new HashMap<>();
        private String token="";
        private boolean active=false,busy=false;
        private int generation=0;
        Monitor(Context context){this.context=context;}
        static int unread(String token){return !token.isEmpty()&&token.equals(countedToken)?unreadCount:0;}
        void start(String t){
            if(!t.equals(token)){stop();token=t;previous.clear();}
            if(active)return;active=true;handler.post(poll);
        }
        void stop(){active=false;generation++;busy=false;handler.removeCallbacksAndMessages(null);previous.clear();token="";countedToken="";unreadCount=0;try{context.getSystemService(NotificationManager.class).cancel(NOTICE);}catch(Exception ignored){}}
        private final Runnable poll=new Runnable(){public void run(){if(!active)return;if(!token.equals(DeviceSession.load(context).optString("token"))){stop();return;}refresh();handler.postDelayed(this,10000);}};
        private void refresh(){
            if(busy)return;busy=true;String t=token;int g=generation;
            new Thread(()->{try{JSONArray rows=request(t,"staff_inbox",new JSONObject()).getJSONArray("data");handler.post(()->{
                if(!active||g!=generation||!t.equals(token))return;busy=false;int count=0;boolean newMessage=false;Map<String,Integer> next=new HashMap<>();
                for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i);if(r==null)continue;String id=r.optString("id");int n=Math.max(0,r.optInt("unread"));count+=n;if(n>previous.getOrDefault(id,0))newMessage=true;next.put(id,n);}
                int old=unreadCount;previous.clear();previous.putAll(next);countedToken=t;unreadCount=count;try{notifyChat(count,newMessage,old);}catch(Exception ignored){}
            });}catch(Exception e){handler.post(()->{if(g!=generation)return;busy=false;if(e instanceof ApiException&&((ApiException)e).status==401)stop();});}},"TeaKap-chat-monitor").start();
        }
        private void notifyChat(int count,boolean alert,int old){
            NotificationManager nm=context.getSystemService(NotificationManager.class);if(count==0){nm.cancel(NOTICE);return;}if(!alert&&count==old)return;
            if(Build.VERSION.SDK_INT>=26){NotificationChannel ch=new NotificationChannel(CHANNEL,"Tea Kap customer messages",NotificationManager.IMPORTANCE_HIGH);ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);nm.createNotificationChannel(ch);}
            Intent open=new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(OPEN_EXTRA,true);
            PendingIntent pi=PendingIntent.getActivity(context,18,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(context,CHANNEL):new Notification.Builder(context);
            b.setSmallIcon(android.R.drawable.ic_dialog_email).setContentTitle("Chat Teakap").setContentText(count+" unread customer message"+(count==1?"":"s")).setContentIntent(pi).setAutoCancel(true).setOnlyAlertOnce(!alert).setVisibility(Notification.VISIBILITY_PRIVATE).setPriority(Notification.PRIORITY_HIGH).setCategory(Notification.CATEGORY_MESSAGE);
            if(Build.VERSION.SDK_INT<26&&alert)b.setDefaults(Notification.DEFAULT_SOUND|Notification.DEFAULT_VIBRATE);if(!alert)b.setOnlyAlertOnce(true);
            nm.notify(NOTICE,b.build());
        }
    }
}


