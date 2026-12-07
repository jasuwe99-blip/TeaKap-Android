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

public class MainActivity extends Activity {
    final int GREEN=0xff008f55, INK=0xff17251e, GRAY=0xff65716b, WHITE=0xffffffff;
    final String[] states={"New","Preparing","Ready","Completed"};
    final ArrayList<Order> orders=new ArrayList<>();
    final Handler handler=new Handler(Looper.getMainLooper());
    LinearLayout root, content; android.content.SharedPreferences prefs;
    String screen="Orders"; int tab=0, next=1, volume=80; boolean silent=false,vibrate=true,testing=false;
    ToneGenerator tone; String printer=""; long testUntil=0;
    final Runnable alarm=new Runnable(){public void run(){
        boolean pending=false; for(Order o:orders) if(o.status==0) pending=true;
        if(pending||SystemClock.elapsedRealtime()<testUntil){
            if(!silent&&volume>0){try{if(tone==null)tone=new ToneGenerator(AudioManager.STREAM_MUSIC,volume);tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,650);}catch(RuntimeException ignored){}}
            if(vibrate){try{Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);if(v!=null&&v.hasVibrator())v.vibrate(250);}catch(Exception ignored){}}
        }else stopTone();
        handler.postDelayed(this,1250);
    }};
    static class Order { int id,status=0; long fee=0; boolean paid=false; final long created=System.currentTimeMillis(); final long subtotal=35000; long total(){return subtotal+fee;} }
    @Override public void onCreate(Bundle b){super.onCreate(b);prefs=getSharedPreferences("teakap_demo",MODE_PRIVATE);volume=prefs.getInt("volume",80);silent=prefs.getBoolean("silent",false);vibrate=prefs.getBoolean("vibrate",true);printer=prefs.getString("printer","");getWindow().setStatusBarColor(WHITE);getWindow().setNavigationBarColor(WHITE);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);render();handler.post(alarm);}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);stopTone();super.onDestroy();}
    void stopTone(){if(tone!=null){tone.stopTone();tone.release();tone=null;}}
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
        LinearLayout head=row();head.setPadding(dp(16),dp(12),dp(16),dp(8));ImageView logo=new ImageView(this);logo.setImageResource(com.teakap.orders.R.drawable.teakap_leaf);head.addView(logo,new LinearLayout.LayoutParams(dp(44),dp(44)));TextView title=text("Tea Kap",25,INK,true);head.addView(title,new LinearLayout.LayoutParams(0,-2,1));head.addView(text("DEMO • Offline",12,GRAY,true));add(root,head);
        TextView demo=text("Sample orders only — not connected to live orders",12,GRAY,false);demo.setPadding(dp(16),0,dp(16),dp(8));add(root,demo);
        if(screen.equals("Orders")){LinearLayout tabs=row();for(int i=0;i<states.length;i++){final int n=i;LinearLayout item=vertical();TextView t=text(states[i],13,tab==i?GREEN:GRAY,true);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(12),0,dp(12));add(item,t);View line=new View(this);line.setBackgroundColor(tab==i?GREEN:0xffe7ebe8);item.addView(line,new LinearLayout.LayoutParams(-1,dp(3)));item.setOnClickListener(v->{tab=n;render();});tabs.addView(item,new LinearLayout.LayoutParams(0,-2,1));}add(root,tabs);}
        ScrollView scroll=new ScrollView(this);content=vertical();content.setPadding(dp(16),dp(18),dp(16),dp(16));scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(screen.equals("Orders"))showOrders();else if(screen.equals("Sales"))showSales();else if(screen.equals("History"))showHistory();else showSettings();
        LinearLayout nav=row();nav.setPadding(dp(4),dp(4),dp(4),dp(8));for(String name:new String[]{"Orders","Sales","History","Settings"}){TextView t=text(name.equals("Settings")?"⚙\nSettings":name.equals("Orders")?"▤\nOrders":name.equals("Sales")?"▥\nSales":"◷\nHistory",14,screen.equals(name)?GREEN:GRAY,true);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(10),0,dp(10));t.setOnClickListener(v->{screen=name;render();});nav.addView(t,new LinearLayout.LayoutParams(0,-2,1));}add(root,nav);
    }
    void showOrders(){boolean found=false;for(Order o:orders)if(o.status==tab){found=true;orderCard(o);}if(!found){gap(content,72);TextView empty=text(tab==0?"No New Orders for Now":"No "+states[tab]+" Orders",18,GRAY,true);empty.setGravity(Gravity.CENTER);add(content,empty);gap(content,8);TextView hint=text("Waiting for customer orders",14,GRAY,false);hint.setGravity(Gravity.CENTER);add(content,hint);}}
    void orderCard(Order o){LinearLayout card=vertical();card.setPadding(dp(16),dp(16),dp(16),dp(12));card.setBackground(bg(0xfff2f6f3,14));label(card,code(o)+"  •  "+states[o.status],18,GREEN,true);gap(card,8);label(card,"Sample Customer · "+money(o.total()),16,INK,true);label(card,"Cash on Delivery · "+(o.paid?"Paid":"Unpaid"),14,GRAY,false);gap(card,10);btn(card,"View Order",()->details(o),false);if(o.status==0)btn(card,"Accept Order",()->{o.status=1;stopIfNoPending();tab=1;render();details(o);},true);add(content,card);gap(content,12);}
    void details(Order o){
        LinearLayout body=vertical();body.setPadding(dp(20),dp(12),dp(20),dp(12));label(body,"Customer: Sample Customer\nContact: 09XX XXX XXXX\nDelivery address: Sample address, Mabalacat\nPayment: Cash on Delivery · "+(o.paid?"Paid":"Unpaid"),15,INK,false);gap(body,12);label(body,"1 × Strawberry & Cream     ₱90.00\n1 × B1G1 Milktea + CC       ₱150.00\n1 × Siomai                           ₱50.00\n1 × French Fries                 ₱60.00",15,INK,false);gap(body,12);label(body,"Subtotal: "+money(o.subtotal)+"\nDelivery fee: "+money(o.fee)+"\nTotal: "+money(o.total()),17,INK,true);gap(body,10);
        ScrollView sv=new ScrollView(this);sv.addView(body);AlertDialog d=new AlertDialog.Builder(this).setTitle(code(o)+" · "+states[o.status]).setView(sv).setNegativeButton("Close",null).create();
        if(o.status==0)btn(body,"Accept Order",()->{o.status=1;stopIfNoPending();tab=1;d.dismiss();render();details(o);},true);
        if(o.status>0){if(o.status<3&&!o.paid)btn(body,"Edit Delivery Fee",()->{d.dismiss();editFee(o);},false);btn(body,"Receipt Preview / Print",()->receipt(o),false);}
        if(o.status>0&&o.status<3&&!o.paid)btn(body,"Confirm Cash Received",()->new AlertDialog.Builder(this).setMessage("Confirm payment of "+money(o.total())+"?").setNegativeButton("Cancel",null).setPositiveButton("Confirm",(a,b)->{o.paid=true;d.dismiss();render();details(o);}).show(),false);
        if(o.status==1)btn(body,"Mark Ready",()->{o.status=2;tab=2;d.dismiss();render();},true);
        if(o.status==2)btn(body,"Complete Order",()->{if(!o.paid){toast("Confirm payment before completing.");return;}o.status=3;tab=3;d.dismiss();render();},true);
        d.show();
    }
    void editFee(Order o){EditText e=new EditText(this);e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);e.setText(String.format(Locale.US,"%.2f",o.fee/100.0));e.setSelectAllOnFocus(true);AlertDialog d=new AlertDialog.Builder(this).setTitle("Delivery fee (₱)").setMessage("Enter 0 for free delivery.").setView(e).setNegativeButton("Cancel",(a,b)->details(o)).setPositiveButton("Save",null).create();d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{try{BigDecimal n=new BigDecimal(e.getText().toString());if(n.signum()<0||n.compareTo(new BigDecimal("999999"))>0)throw new Exception();o.fee=n.movePointRight(2).longValueExact();d.dismiss();render();details(o);}catch(Exception ex){e.setError("Enter a valid non-negative amount (up to 2 decimals)");}}));d.show();}
    String receiptText(Order o){SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US);f.setTimeZone(TimeZone.getTimeZone("Asia/Manila"));return "TEAKAP MILKTEA BAR CO.\nMabalacat, Pampanga\n--------------------------------\nReceipt No.: "+code(o)+"\nDate: "+f.format(new Date(o.created))+"\nCustomer: Sample Customer\nContact: 09XX XXX XXXX\nDelivery Address:\nSample address, Mabalacat\n--------------------------------\nStrawberry & Cream\n1 x 90.00                 90.00\nB1G1 Milktea + CC\n1 x 150.00               150.00\nSiomai\n1 x 50.00                 50.00\nFrench Fries\n1 x 60.00                 60.00\n--------------------------------\nSubtotal: "+money(o.subtotal)+"\n"+(o.fee>0?"Delivery Fee: "+money(o.fee)+"\n":"")+"TOTAL: "+money(o.total())+"\nPayment: Cash on Delivery\nStatus: "+(o.paid?"Paid":"Unpaid")+"\n--------------------------------\nThank you po!\nFollow our Facebook Page:\nTeakap Mabalacat\nSAMPLE RECEIPT - DEMO ONLY\n";}
    void receipt(Order o){ScrollView s=new ScrollView(this);ImageView t=new ImageView(this);t.setAdjustViewBounds(true);t.setScaleType(ImageView.ScaleType.FIT_CENTER);t.setImageBitmap(receiptBitmap(receiptText(o)));s.addView(t,new ScrollView.LayoutParams(-1,-2));new AlertDialog.Builder(this).setTitle("Receipt preview · 57 mm roll").setView(s).setNegativeButton("Close",null).setPositiveButton("Print",(a,b)->print(receiptText(o))).show();}
    void showSales(){long total=0;int count=0;for(Order o:orders)if(o.status==3&&o.paid){total+=o.total();count++;}label(content,"Sales (demo)",24,INK,true);gap(content,16);label(content,"Today's completed orders",15,GRAY,false);label(content,money(total),32,GREEN,true);label(content,count+" completed paid orders",15,GRAY,false);gap(content,20);label(content,"This month (demo session)",15,GRAY,false);label(content,money(total),24,GREEN,true);}
    void showHistory(){label(content,"Completed orders",22,INK,true);gap(content,12);boolean any=false;for(Order o:orders)if(o.status==3){any=true;orderCard(o);}if(!any)label(content,"No completed orders.",15,GRAY,false);}
    void showSettings(){label(content,"Settings",24,INK,true);gap(content,18);label(content,"Notification sound",18,INK,true);gap(content,8);TextView level=text("Alarm volume: "+(silent?0:volume)+"%",16,INK,true);add(content,level);SeekBar seek=new SeekBar(this);seek.setMax(100);seek.setProgress(volume);seek.setEnabled(!silent);add(content,seek);seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}public void onProgressChanged(SeekBar s,int p,boolean from){if(from){volume=p;prefs.edit().putInt("volume",p).apply();level.setText("Alarm volume: "+p+"%");stopTone();}}});Switch mute=new Switch(this);mute.setText("Silent mode");mute.setChecked(silent);add(content,mute);mute.setOnCheckedChangeListener((b,v)->{silent=v;prefs.edit().putBoolean("silent",v).apply();seek.setEnabled(!v);level.setText("Alarm volume: "+(v?0:volume)+"%");stopTone();});gap(content,8);Switch vib=new Switch(this);vib.setText("Vibration");vib.setChecked(vibrate);add(content,vib);vib.setOnCheckedChangeListener((b,v)->{vibrate=v;prefs.edit().putBoolean("vibrate",v).apply();});gap(content,12);btn(content,"Test Alarm (5 seconds)",()->{testUntil=SystemClock.elapsedRealtime()+5000;toast(silent?"Silent mode is on":"Testing alarm");},false);gap(content,14);label(content,"Bluetooth printer",18,INK,true);label(content,printer.isEmpty()?"No printer selected":"Selected device: "+printer,14,GRAY,false);gap(content,8);btn(content,"Select Paired Printer",()->choosePrinter(),false);btn(content,"Receipt text size: "+printSizeName(),()->choosePrintSize(),false);btn(content,"Test Print",()->print("TEA KAP\n--------------------------------\nPrinter test - demo\n1 x 90.00      90.00\nTOTAL: ₱90.00\n--------------------------------\nThank you po!\n"),false);gap(content,14);label(content,"Demo controls",18,INK,true);label(content,"Creates a local sample order; no real order or payment is sent.",14,GRAY,false);gap(content,8);btn(content,"Simulate New Order",()->{Order o=new Order();o.id=next++;orders.add(o);screen="Orders";tab=0;render();},true);}
    boolean bluetoothPermission(){if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},19);return false;}return true;}
    void choosePrinter(){if(!bluetoothPermission())return;BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();if(a==null||!a.isEnabled()){toast("Enable Bluetooth and pair your printer in Android settings first.");return;}ArrayList<BluetoothDevice> ds=new ArrayList<>(a.getBondedDevices());if(ds.isEmpty()){toast("Pair your printer in Android Bluetooth settings first.");return;}String[] labels=new String[ds.size()];for(int i=0;i<ds.size();i++)labels[i]=ds.get(i).getName()+"\n"+ds.get(i).getAddress();new AlertDialog.Builder(this).setTitle("Select paired printer").setItems(labels,(d,i)->{printer=ds.get(i).getAddress();prefs.edit().putString("printer",printer).apply();render();}).show();}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==19&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)choosePrinter();}
    void print(String message){if(!bluetoothPermission())return;if(printer.isEmpty()){toast("Select a paired printer in Settings first.");return;}String address=printer;new Thread(()->{try{BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();if(a==null||!a.isEnabled())throw new IOException("Bluetooth disabled");BluetoothDevice device=a.getRemoteDevice(address);UUID spp=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");try(BluetoothSocket socket=device.createRfcommSocketToServiceRecord(spp)){socket.connect();OutputStream stream=socket.getOutputStream();stream.write(new byte[]{27,64});stream.write(raster(message));stream.write(new byte[]{10,10,10});stream.flush();}runOnUiThread(()->toast("Print data sent. Check printer output."));}catch(Exception e){runOnUiThread(()->toast("Print failed: "+e.getMessage()));}}).start();}
    int printSize(){int n=prefs.getInt("receipt_text_size",24);return n==20||n==28?n:24;}
    String printSizeName(){int n=printSize();return n==20?"Normal":n==28?"Extra large":"Large";}
    void choosePrintSize(){String[] sizes={"Normal","Large (recommended)","Extra large"};int[] values={20,24,28};int n=printSize();new AlertDialog.Builder(this).setTitle("Receipt text size").setSingleChoiceItems(sizes,n==20?0:n==28?2:1,(d,i)->{prefs.edit().putInt("receipt_text_size",values[i]).apply();d.dismiss();render();}).setNegativeButton("Cancel",null).show();}
    Bitmap receiptBitmap(String message){
        final int width=384, margin=8, usable=width-2*margin, size=printSize();
        ArrayList<String> lines=new ArrayList<>();ArrayList<Integer> styles=new ArrayList<>();
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);
        String[] original=message.split("\n",-1);
        for(int i=0;i<original.length;i++){
            String line=original[i];if(i==original.length-1&&line.isEmpty())continue;
            if(line.matches("-{8,}")){lines.add("");styles.add(3);continue;}
            int style=i==0?1:line.startsWith("TOTAL:")?2:0;
            p.setTypeface(Typeface.create("monospace",style==0?Typeface.NORMAL:Typeface.BOLD));
            p.setTextSize(size+(style==0?0:4));
            if(line.matches("^\\d+ x .*\\s{2,}\\S+$")){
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
        int h=16;for(int style:styles)h+=style==3?14:size+(style==1||style==2?12:8);
        Bitmap b=Bitmap.createBitmap(width,h,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);c.drawColor(Color.WHITE);int y=8;
        for(int i=0;i<lines.size();i++){
            String line=lines.get(i);int style=styles.get(i);
            if(style==3){p.setStrokeWidth(2);c.drawLine(margin,y+6,width-margin,y+6,p);y+=14;continue;}
            p.setTypeface(Typeface.create("monospace",style==1||style==2?Typeface.BOLD:Typeface.NORMAL));
            p.setTextSize(size+(style==1||style==2?4:0));
            float baseline=y-p.ascent();
            if(style==4){String[] pair=line.split("\t",2);c.drawText(pair[0],margin,baseline,p);c.drawText(pair[1],width-margin-p.measureText(pair[1]),baseline,p);}
            else c.drawText(line,style==1?Math.max(margin,(width-p.measureText(line))/2):margin,baseline,p);
            y+=size+(style==1||style==2?12:8);
        }
        return b;
    }
    byte[] raster(String message)throws IOException{
        Bitmap b=receiptBitmap(message);int width=b.getWidth(),h=b.getHeight(),bytes=width/8;
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int start=0;start<h;start+=128){int n=Math.min(128,h-start);out.write(new byte[]{29,118,48,0,(byte)bytes,0,(byte)(n&255),(byte)(n>>8)});for(int y=start;y<start+n;y++)for(int x=0;x<width;x+=8){int v=0;for(int k=0;k<8;k++)if(Color.red(b.getPixel(x+k,y))<160)v|=128>>k;out.write(v);}}
        b.recycle();return out.toByteArray();
    }
}
