package com.muse_toolbox.app;
import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.ValueCallback;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends Activity {
    private WebView web;
    private final AtomicInteger notifySeq = new AtomicInteger(1000);
    // sensor cache
    private volatile float lightLux=-1, pressureHpa=-1, proximity=-1, stepCount=-1, beta=0, gamma=0;
    private volatile String magnetometer="", gravity="", rotationVector="";
    private volatile boolean stepDetector=false, sensorsStarted=false;
    private volatile float magX=0, magY=0, magZ=0; private volatile long magAt=0; private volatile int magAccuracy=-1;
    private PermissionRequest pendingWebPermission=null;
    private ValueCallback<Uri[]> fileChooserCallback=null;
    private static final int FILE_CHOOSER_REQ=44;
    private volatile boolean micRunning=false; private volatile double micDb=0; private Thread micThread=null; private AudioRecord micRecord=null;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        web = new WebView(this);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        web.setBackgroundColor(Color.rgb(240,244,238));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setTextZoom(100);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        // v3.54 外链处理：影视平台等 http(s) 外链不在 WebView 里打开
        // （平台把 WebView 当异常环境，弹下载/充会员落地页甚至白屏），
        // 改交系统浏览器直达；App scheme（miguvideo://、bilibili:// 等）
        // 尝试拉起对应 App，没装就提示，不再报网页错误页。
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest req){
                try{
                    Uri u=req.getUrl();
                    if(u==null)return false;
                    String scheme=u.getScheme()==null?"":u.getScheme().toLowerCase();
                    if("file".equals(scheme)||"about".equals(scheme)||"data".equals(scheme)||"blob".equals(scheme))
                        return false;
                    if("http".equals(scheme)||"https".equals(scheme)){
                        if(!req.isForMainFrame())return false;
                        Intent i=new Intent(Intent.ACTION_VIEW,u);
                        i.addCategory(Intent.CATEGORY_BROWSABLE);
                        startActivity(i);
                        return true;
                    }
                    try{
                        Intent i=new Intent(Intent.ACTION_VIEW,u);
                        i.addCategory(Intent.CATEGORY_BROWSABLE);
                        startActivity(i);
                    }catch(Exception e){
                        Toast.makeText(MainActivity.this,"没装这个平台的 App，用上面的免费平台在浏览器看",Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }catch(Exception e){ return false; }
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onPermissionRequest(final PermissionRequest request){
                // v3.43 分贝仪：网页 getUserMedia 的音频捕获请求转发到系统运行时权限。
                // 已授权直接放行；未授权先弹系统权限框，用户点允许后自动 grant，
                // JS 的 getUserMedia Promise 随即 resolve 并直接开始测量（不用再点一次）。
                boolean audio=false;
                for(String r:request.getResources())
                    if(PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) audio=true;
                if(!audio){ request.deny(); return; }
                if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){
                    request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                }else{
                    if(pendingWebPermission!=null){ try{pendingWebPermission.deny();}catch(Exception ignored){} }
                    pendingWebPermission=request;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},43);
                }
            }
            @Override public void onPermissionRequestCanceled(PermissionRequest request){
                if(pendingWebPermission==request) pendingWebPermission=null;
            }
            // v3.44 文件选择：音乐导入音频/素材处理导入图片视频等 <input type=file>
            // 在 WebView 里必须由原生 onShowFileChooser 拉起系统文件选择器，
            // 之前没接所以点了没反应。支持多选与 accept 类型过滤。
            @Override public boolean onShowFileChooser(WebView view,ValueCallback<Uri[]> callback,
                    WebChromeClient.FileChooserParams params){
                if(fileChooserCallback!=null){
                    try{ fileChooserCallback.onReceiveValue(null); }catch(Exception ignored){}
                }
                fileChooserCallback=callback;
                Intent intent=null;
                try{ intent=params.createIntent(); }catch(Exception ignored){}
                if(intent==null){
                    intent=new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                }
                try{
                    String[] types=params.getAcceptTypes();
                    if(types!=null&&types.length==1&&types[0]!=null&&!types[0].isEmpty())
                        intent.setType(types[0]);
                    else if(types!=null&&types.length>1){
                        intent.setType("*/*");
                        intent.putExtra(Intent.EXTRA_MIME_TYPES,types);
                    }
                    if(params.getMode()==WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                }catch(Exception ignored){}
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try{
                    startActivityForResult(Intent.createChooser(intent,"选择文件"),FILE_CHOOSER_REQ);
                    return true;
                }catch(Exception e){
                    fileChooserCallback=null;
                    try{ callback.onReceiveValue(null); }catch(Exception ignored){}
                    Toast.makeText(MainActivity.this,"打不开文件选择器",Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });
        Bridge bridge = new Bridge();
        web.addJavascriptInterface(bridge, "MuseNative");
        setContentView(web);
        startSensors();
        web.loadUrl("file:///android_asset/index.html");
    }
    private void startSensors(){
        if(sensorsStarted) return; sensorsStarted=true;
        try{
            SensorManager sm=(SensorManager)getSystemService(SENSOR_SERVICE);
            if(sm==null) return;
            SensorEventListener l=new SensorEventListener(){
                public void onSensorChanged(SensorEvent e){
                    float[] v=e.values;
                    switch(e.sensor.getType()){
                        case Sensor.TYPE_LIGHT: lightLux=v[0]; break;
                        case Sensor.TYPE_PRESSURE: pressureHpa=v[0]; break;
                        case Sensor.TYPE_PROXIMITY: proximity=v[0]; break;
                        case Sensor.TYPE_STEP_COUNTER: stepCount=v[0]; break;
                        case Sensor.TYPE_STEP_DETECTOR: stepDetector=true; break;
                        case Sensor.TYPE_MAGNETIC_FIELD: magnetometer=v[0]+","+v[1]+","+v[2]; magX=v[0]; magY=v[1]; magZ=v[2]; magAt=System.currentTimeMillis(); break;
                        case Sensor.TYPE_GRAVITY: gravity=v[0]+","+v[1]+","+v[2]; break;
                        case Sensor.TYPE_ROTATION_VECTOR: rotationVector=v[0]+","+v[1]+","+v[2]; break;
                        case Sensor.TYPE_ORIENTATION: beta=v[1]; gamma=v[2]; break;
                    }
                }
                public void onAccuracyChanged(Sensor s,int a){ if(s.getType()==Sensor.TYPE_MAGNETIC_FIELD)magAccuracy=a; }
            };
            int[] types={Sensor.TYPE_LIGHT,Sensor.TYPE_PRESSURE,Sensor.TYPE_PROXIMITY,
                Sensor.TYPE_STEP_COUNTER,Sensor.TYPE_STEP_DETECTOR,Sensor.TYPE_MAGNETIC_FIELD,
                Sensor.TYPE_GRAVITY,Sensor.TYPE_ROTATION_VECTOR,Sensor.TYPE_ORIENTATION};
            for(int t:types){ Sensor sen=sm.getDefaultSensor(t);
                if(sen!=null) sm.registerListener(l,sen,
                    t==Sensor.TYPE_MAGNETIC_FIELD?SensorManager.SENSOR_DELAY_GAME:SensorManager.SENSOR_DELAY_NORMAL); }
        }catch(Exception ignored){}
    }
    @Override protected void onPause(){ super.onPause(); if(web!=null)web.onPause(); }
    @Override protected void onResume(){ super.onResume(); if(web!=null)web.onResume(); }
    @Override public void onBackPressed(){ if(web!=null&&web.canGoBack())web.goBack(); else super.onBackPressed(); }

    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=FILE_CHOOSER_REQ||fileChooserCallback==null) return;
        ValueCallback<Uri[]> cb=fileChooserCallback; fileChooserCallback=null;
        Uri[] result=null;
        if(resultCode==RESULT_OK&&data!=null){
            try{
                ClipData clip=data.getClipData();
                if(clip!=null&&clip.getItemCount()>0){
                    result=new Uri[clip.getItemCount()];
                    for(int i=0;i<clip.getItemCount();i++) result[i]=clip.getItemAt(i).getUri();
                }else if(data.getData()!=null){
                    result=new Uri[]{data.getData()};
                }
            }catch(Exception ignored){}
        }
        try{ cb.onReceiveValue(result); }catch(Exception ignored){}
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==43&&pendingWebPermission!=null){
            PermissionRequest req=pendingWebPermission; pendingWebPermission=null;
            boolean ok=grantResults.length>0&&grantResults[0]==PackageManager.PERMISSION_GRANTED;
            try{
                if(ok) req.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                else req.deny();
            }catch(Exception ignored){}
        }
    }
    private void stopMicMeterInternal(){
        micRunning=false;
        try{ if(micRecord!=null){ micRecord.stop(); micRecord.release(); } }catch(Exception ignored){}
        micRecord=null; micThread=null;
    }
    @Override protected void onDestroy(){ stopMicMeterInternal(); super.onDestroy(); }

    public class Bridge {
        private JSONObject obj(){ return new JSONObject(); }
        private void put(JSONObject o,String k,Object v){ try{ if(v!=null)o.put(k,v);}catch(Exception ignored){} }

        @JavascriptInterface public String getAppInfo(){
            JSONObject o=obj();
            try{ PackageInfo pi=getPackageManager().getPackageInfo(getPackageName(),0);
                put(o,"appName","暮色工具箱"); put(o,"versionName",pi.versionName);
                put(o,"versionCode",Build.VERSION.SDK_INT>=28?pi.getLongVersionCode():pi.versionCode);
                put(o,"packageName",getPackageName());
            }catch(Exception ignored){}
            return o.toString();
        }
        @JavascriptInterface public String getDeviceHash(){
            /* 只回哈希：ANDROID_ID 删应用重装不变，用于下载量按设备判重，原值不出设备 */
            try{
                String aid=Settings.Secure.getString(getContentResolver(),Settings.Secure.ANDROID_ID);
                if(aid==null||aid.isEmpty())return "";
                java.security.MessageDigest md=java.security.MessageDigest.getInstance("SHA-256");
                byte[] h=md.digest((aid+"|"+getPackageName()).getBytes("UTF-8"));
                StringBuilder sb=new StringBuilder();
                for(int i=0;i<12;i++)sb.append(String.format("%02x",h[i]));
                return sb.toString();
            }catch(Exception e){ return ""; }
        }
        @JavascriptInterface public String getDeviceInfo(){
            JSONObject o=obj(); PackageManager pm=getPackageManager();
            put(o,"brand",Build.BRAND); put(o,"manufacturer",Build.MANUFACTURER);
            put(o,"model",Build.MODEL); put(o,"device",Build.DEVICE);
            put(o,"product",Build.PRODUCT); put(o,"board",Build.BOARD);
            put(o,"hardware",Build.HARDWARE); put(o,"androidVersion",Build.VERSION.RELEASE);
            put(o,"sdkInt",Build.VERSION.SDK_INT); put(o,"codename",Build.VERSION.CODENAME);
            if(Build.VERSION.SDK_INT>=23) put(o,"securityPatch",Build.VERSION.SECURITY_PATCH);
            put(o,"baseband",Build.getRadioVersion()); put(o,"fingerprint",Build.FINGERPRINT);
            put(o,"host",Build.HOST); put(o,"tags",Build.TAGS); put(o,"type",Build.TYPE);
            put(o,"user",Build.USER); put(o,"incremental",Build.VERSION.INCREMENTAL);
            put(o,"buildId",Build.ID); put(o,"bootloader",Build.BOOTLOADER);
            if(Build.VERSION.SDK_INT>=31){ put(o,"soc",Build.SOC_MODEL); put(o,"cpuHardware",Build.SOC_MANUFACTURER+" "+Build.SOC_MODEL); }
            else put(o,"cpuHardware",Build.HARDWARE);
            try{ android.app.ActivityManager am=(android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);
                android.app.ActivityManager.MemoryInfo mi=new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                put(o,"totalMemBytes",mi.totalMem); put(o,"availMemBytes",mi.availMem);
                put(o,"lowMemThresholdBytes",mi.threshold); put(o,"lowMemory",mi.lowMemory);
            }catch(Exception ignored){}
            try{ DisplayMetrics dm=new DisplayMetrics();
                getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                put(o,"physicalWidth",dm.widthPixels); put(o,"physicalHeight",dm.heightPixels);
                put(o,"refreshRate",getWindowManager().getDefaultDisplay().getRefreshRate());
            }catch(Exception ignored){}
            try{ ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
                NetworkCapabilities nc=cm.getNetworkCapabilities(cm.getActiveNetwork());
                if(nc!=null) put(o,"uplinkMbps",nc.getLinkUpstreamBandwidthKbps()/1000.0);
            }catch(Exception ignored){}
            try{ WifiManager wm=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
                put(o,"wifiState",wm!=null&&wm.isWifiEnabled());
            }catch(Exception ignored){}
            put(o,"nfc",NfcAdapter.getDefaultAdapter(MainActivity.this)!=null);
            put(o,"usbOtg",pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST));
            put(o,"ir",pm.hasSystemFeature(PackageManager.FEATURE_CONSUMER_IR));
            put(o,"torch",pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH));
            put(o,"autofocus",pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_AUTOFOCUS));
            put(o,"faceUnlock",Build.VERSION.SDK_INT>=29&&pm.hasSystemFeature(PackageManager.FEATURE_FACE));
            put(o,"stylus",pm.hasSystemFeature("android.hardware.touchscreen.pen"));
            SensorManager sm=(SensorManager)getSystemService(SENSOR_SERVICE);
            if(sm!=null){ put(o,"sensorCount",sm.getSensorList(Sensor.TYPE_ALL).size());
                put(o,"proximitySensor",sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)!=null); }
            try{ android.bluetooth.BluetoothAdapter ba=android.bluetooth.BluetoothManager.class.cast(
                    getSystemService(BLUETOOTH_SERVICE)).getAdapter();
                if(ba!=null){ put(o,"bluetoothName",ba.getName());
                    try{put(o,"bluetoothAddress",ba.getAddress());}catch(SecurityException ignored){} }
            }catch(Exception ignored){}
            try{ put(o,"encryption",Settings.Secure.getInt(getContentResolver(),"encryption_status",-1)); }catch(Exception ignored){}
            put(o,"keyStore",true);
            if(Build.VERSION.SDK_INT>=28) put(o,"strongBox",pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE));
            try{ put(o,"developerOptions",Settings.Global.getInt(getContentResolver(),Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,0)==1);
                put(o,"usbDebugging",Settings.Global.getInt(getContentResolver(),Settings.Global.ADB_ENABLED,0)==1);
            }catch(Exception ignored){}
            return o.toString();
        }
        @JavascriptInterface public String getBatteryInfo(){
            JSONObject o=obj();
            try{ Intent i=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if(i!=null){
                    int lvl=i.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);
                    int scale=i.getIntExtra(BatteryManager.EXTRA_SCALE,100);
                    if(lvl>=0) put(o,"level",Math.round(lvl*100f/scale));
                    int st=i.getIntExtra(BatteryManager.EXTRA_STATUS,-1);
                    put(o,"charging",st==BatteryManager.BATTERY_STATUS_CHARGING||st==BatteryManager.BATTERY_STATUS_FULL);
                    int plug=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0);
                    put(o,"chargePlug",plug==BatteryManager.BATTERY_PLUGGED_USB?"USB":
                        plug==BatteryManager.BATTERY_PLUGGED_AC?"AC":
                        plug==BatteryManager.BATTERY_PLUGGED_WIRELESS?"无线":"未充电");
                    int health=i.getIntExtra(BatteryManager.EXTRA_HEALTH,-1);
                    put(o,"batteryHealth",health==BatteryManager.BATTERY_HEALTH_GOOD?"良好":
                        health==BatteryManager.BATTERY_HEALTH_OVERHEAT?"过热":
                        health==BatteryManager.BATTERY_HEALTH_DEAD?"损坏":
                        health==BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE?"过压":
                        health==BatteryManager.BATTERY_HEALTH_COLD?"低温":"未知");
                    if(Build.VERSION.SDK_INT>=34){
                        int cyc=i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT,-1);
                        if(cyc>=0) put(o,"batteryCycles",cyc);
                    }
                    put(o,"batteryTechnology",i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY));
                    int t=i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1);
                    if(t>=0) put(o,"batteryTempC",t/10.0);
                    put(o,"batteryVoltageMv",i.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1));
                }
                BatteryManager bm=(BatteryManager)getSystemService(BATTERY_SERVICE);
                if(bm!=null){
                    int cap=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    int charge=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER); // µAh
                    if(charge>0&&cap>0){
                        int fullMah=charge/1000*100/cap;
                        put(o,"currentCapacityMah",fullMah);
                    }
                    // design capacity via PowerProfile reflection (best effort)
                    try{ Object pp=Class.forName("com.android.internal.os.PowerProfile")
                            .getConstructor(Context.class).newInstance(MainActivity.this);
                        double d=(Double)pp.getClass().getMethod("getBatteryCapacity").invoke(pp);
                        if(d>0){ put(o,"designCapacityMah",(int)d);
                            if(o.has("currentCapacityMah"))
                                put(o,"batteryHealthPercent",Math.round(o.getInt("currentCapacityMah")*100.0/d));
                        }
                    }catch(Exception ignored){}
                }
            }catch(Exception ignored){}
            return o.toString();
        }
        @JavascriptInterface public String getStorageInfo(){
            JSONObject o=obj();
            try{ StatFs sf=new StatFs(Environment.getDataDirectory().getPath());
                put(o,"internalTotalBytes",sf.getTotalBytes());
                put(o,"internalFreeBytes",sf.getAvailableBytes());
                put(o,"internalUsedBytes",sf.getTotalBytes()-sf.getAvailableBytes());
            }catch(Exception ignored){}
            try{ File ext=getExternalFilesDir(null);
                if(ext!=null){ StatFs sf=new StatFs(ext.getPath());
                    put(o,"externalTotalBytes",sf.getTotalBytes());
                    put(o,"externalFreeBytes",sf.getAvailableBytes()); }
            }catch(Exception ignored){}
            return o.toString();
        }
        @JavascriptInterface public String getInstalledApps(){
            JSONObject o=obj(); int total=0,sys=0;
            try{ List<ApplicationInfo> apps=getPackageManager().getInstalledApplications(0);
                for(ApplicationInfo a:apps){ total++;
                    if((a.flags&ApplicationInfo.FLAG_SYSTEM)!=0) sys++; }
            }catch(Exception ignored){}
            put(o,"total",total); put(o,"system",sys); put(o,"user",total-sys);
            return o.toString();
        }
        @JavascriptInterface public String getSensorSnapshot(){
            JSONObject o=obj();
            if(lightLux>=0)put(o,"lightLux",(double)lightLux);
            if(pressureHpa>=0)put(o,"pressureHpa",(double)pressureHpa);
            if(proximity>=0)put(o,"proximity",(double)proximity);
            if(stepCount>=0)put(o,"stepCount",(double)stepCount);
            put(o,"beta",(double)beta); put(o,"gamma",(double)gamma);
            if(!magnetometer.isEmpty())put(o,"magnetometer",magnetometer);
            if(!gravity.isEmpty())put(o,"gravity",gravity);
            if(!rotationVector.isEmpty())put(o,"rotationVector",rotationVector);
            put(o,"stepDetector",stepDetector);
            return o.toString();
        }
        @JavascriptInterface public String getMagnetometer(){
            // v3.43 金属探测器原生磁力计真值（µT）：模长与手机朝向无关，转动不误报
            JSONObject o=obj();
            boolean avail=magAt>0&&(System.currentTimeMillis()-magAt)<5000;
            put(o,"available",avail);
            if(avail){
                double m=Math.sqrt((double)magX*magX+(double)magY*magY+(double)magZ*magZ);
                put(o,"x",(double)magX); put(o,"y",(double)magY); put(o,"z",(double)magZ);
                put(o,"magnitude",m); put(o,"accuracy",magAccuracy); put(o,"timestamp",magAt);
            }
            return o.toString();
        }
        @JavascriptInterface public boolean hasMicrophonePermission(){
            return checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
        }
        @JavascriptInterface public String requestMicrophonePermission(){
            if(hasMicrophonePermission())return "granted";
            runOnUiThread(()->requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},44));
            return "denied";
        }
        @JavascriptInterface public boolean startMicMeter(){
            // v3.43 分贝仪原生兜底：WebView getUserMedia 万一仍失败时，AudioRecord 直读电平
            if(!hasMicrophonePermission())return false;
            if(micRunning)return true;
            try{
                int sr=44100;
                int min=AudioRecord.getMinBufferSize(sr,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
                if(min<=0)return false;
                final AudioRecord rec=new AudioRecord(MediaRecorder.AudioSource.MIC,sr,
                    AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(min,sr/2));
                if(rec.getState()!=AudioRecord.STATE_INITIALIZED){ rec.release(); return false; }
                micRecord=rec; micRunning=true; micDb=0;
                micThread=new Thread(()->{
                    short[] buf=new short[2048];
                    try{
                        rec.startRecording();
                        while(micRunning){
                            int n=rec.read(buf,0,buf.length);
                            if(n<=0)continue;
                            double sum=0; for(int i=0;i<n;i++){ double v=buf[i]/32768.0; sum+=v*v; }
                            double rms=Math.sqrt(sum/n);
                            micDb=20*Math.log10(Math.max(rms,1e-7))+100;
                        }
                    }catch(Exception ignored){}
                });
                micThread.setDaemon(true); micThread.start();
                return true;
            }catch(Exception e){ stopMicMeterInternal(); return false; }
        }
        @JavascriptInterface public double getMicLevelDb(){ return micRunning?micDb:-1; }
        @JavascriptInterface public boolean stopMicMeter(){ stopMicMeterInternal(); return true; }
        @JavascriptInterface public boolean setTorch(boolean on){
            try{ CameraManager cm=(CameraManager)getSystemService(CAMERA_SERVICE);
                for(String id:cm.getCameraIdList()){
                    Boolean flash=cm.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if(flash!=null&&flash){ cm.setTorchMode(id,on); return true; }
                }
            }catch(Exception ignored){}
            return false;
        }
        @JavascriptInterface public boolean vibrate(String patternJson){
            try{ Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);
                if(v==null||!v.hasVibrator())return false;
                long[] pat;
                try{ JSONArray a=new JSONArray(patternJson); pat=new long[a.length()];
                    for(int i=0;i<a.length();i++)pat[i]=a.optLong(i,0);
                }catch(Exception e){ pat=new long[]{0,200}; }
                if(pat.length==1)pat=new long[]{0,pat[0]};
                if(Build.VERSION.SDK_INT>=26)
                    v.vibrate(VibrationEffect.createWaveform(pat,-1));
                else v.vibrate(pat,-1);
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean notify(String title,String body){
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    !=PackageManager.PERMISSION_GRANTED)
                runOnUiThread(()->requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},7));
            NotifyReceiver.show(MainActivity.this,notifySeq.incrementAndGet(),title,body);
            return true;
        }
        @JavascriptInterface public String requestNotificationPermission(){
            if(Build.VERSION.SDK_INT<33)return "granted";
            if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
                return "granted";
            runOnUiThread(()->requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},7));
            return "denied";
        }
        private PendingIntent alarmPi(String id,String title,String body,boolean create){
            Intent i=new Intent(MainActivity.this,NotifyReceiver.class);
            i.putExtra("id",id.hashCode()); i.putExtra("title",title); i.putExtra("body",body);
            int flags=PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE;
            if(!create)flags|=PendingIntent.FLAG_NO_CREATE;
            return PendingIntent.getBroadcast(MainActivity.this,id.hashCode(),i,flags);
        }
        @JavascriptInterface public boolean scheduleNotification(String id,String title,String body,double delayMs){
            try{ AlarmManager am=(AlarmManager)getSystemService(ALARM_SERVICE);
                long at=System.currentTimeMillis()+(long)delayMs;
                PendingIntent pi=alarmPi(id,title,body,true);
                if(Build.VERSION.SDK_INT>=31&&am.canScheduleExactAlarms())
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi);
                else if(Build.VERSION.SDK_INT>=23)
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi);
                else am.set(AlarmManager.RTC_WAKEUP,at,pi);
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean cancelNotification(String id){
            try{ AlarmManager am=(AlarmManager)getSystemService(ALARM_SERVICE);
                PendingIntent pi=alarmPi(id,"","",false);
                if(pi!=null){ am.cancel(pi); pi.cancel(); }
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean saveFile(String name,String mime,String base64){
            try{ byte[] data=Base64.decode(base64,Base64.DEFAULT);
                String safe=name.replaceAll("[\\\\/:*?\"<>|]","_");
                if(Build.VERSION.SDK_INT>=29){
                    ContentValues cv=new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME,safe);
                    cv.put(MediaStore.Downloads.MIME_TYPE,mime==null?"application/octet-stream":mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS);
                    Uri uri=getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cv);
                    if(uri==null)return false;
                    try(OutputStream os=getContentResolver().openOutputStream(uri)){ os.write(data); }
                    return true;
                }else{
                    File dir=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if(!dir.exists())dir.mkdirs();
                    try(FileOutputStream fos=new FileOutputStream(new File(dir,safe))){ fos.write(data); }
                    return true;
                }
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean shareText(String title,String text){
            try{ Intent i=new Intent(Intent.ACTION_SEND);
                i.setType("text/plain"); i.putExtra(Intent.EXTRA_SUBJECT,title);
                i.putExtra(Intent.EXTRA_TEXT,text);
                startActivity(Intent.createChooser(i,title==null?"分享":title));
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean shareFile(String name,String mime,String base64){
            try{ byte[] data=Base64.decode(base64,Base64.DEFAULT);
                String safe=name.replaceAll("[\\\\/:*?\"<>|]","_");
                File dir=new File(getCacheDir(),"share"); if(!dir.exists())dir.mkdirs();
                File f=new File(dir,safe);
                try(FileOutputStream fos=new FileOutputStream(f)){ fos.write(data); }
                Uri uri=Uri.parse("content://"+getPackageName()+".fileprovider/share/"+safe);
                // FileProvider without androidx: use MediaStore fallback if provider absent
                Intent i=new Intent(Intent.ACTION_SEND);
                i.setType(mime==null?"application/octet-stream":mime);
                i.putExtra(Intent.EXTRA_STREAM,uri);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i,"分享"));
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean shareApk(String title,String text){
            try{
                // 复制自身安装包到缓存，再走 ShareProvider 分享给朋友直接安装
                String src=getApplicationInfo().sourceDir;
                if(src==null)return false;
                File dir=new File(getCacheDir(),"share"); if(!dir.exists())dir.mkdirs();
                String safe="暮色工具箱.apk";
                File f=new File(dir,safe);
                try(FileInputStream in=new FileInputStream(src);
                    FileOutputStream out=new FileOutputStream(f)){
                    byte[] buf=new byte[65536]; int n;
                    while((n=in.read(buf))>0)out.write(buf,0,n);
                }
                Uri uri=new Uri.Builder().scheme("content")
                    .authority(getPackageName()+".fileprovider")
                    .appendPath("share").appendPath(safe).build();
                Intent i=new Intent(Intent.ACTION_SEND);
                i.setType("application/vnd.android.package-archive");
                i.putExtra(Intent.EXTRA_STREAM,uri);
                i.putExtra(Intent.EXTRA_SUBJECT,title==null?"暮色工具箱":title);
                i.putExtra(Intent.EXTRA_TITLE,title==null?"暮色工具箱":title);
                if(text!=null)i.putExtra(Intent.EXTRA_TEXT,text);
                i.setClipData(ClipData.newUri(getContentResolver(),safe,uri));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i,title==null?"分享暮色工具箱":title));
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean keepScreenOn(boolean on){
            runOnUiThread(()->{
                if(on)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
            return true;
        }
        @JavascriptInterface public boolean setBrightness(double v){
            runOnUiThread(()->{
                WindowManager.LayoutParams lp=getWindow().getAttributes();
                lp.screenBrightness=v<0?-1:(float)Math.max(0.01,Math.min(1,v));
                getWindow().setAttributes(lp);
            });
            return true;
        }
        @JavascriptInterface public boolean openSettings(String page){
            try{ String action;
                switch(page==null?"app":page){
                    case "battery": action=Settings.ACTION_BATTERY_SAVER_SETTINGS; break;
                    case "apps": action=Settings.ACTION_APPLICATION_SETTINGS; break;
                    case "wifi": action=Settings.ACTION_WIFI_SETTINGS; break;
                    case "bluetooth": action=Settings.ACTION_BLUETOOTH_SETTINGS; break;
                    case "display": action=Settings.ACTION_DISPLAY_SETTINGS; break;
                    case "about": action=Settings.ACTION_DEVICE_INFO_SETTINGS; break;
                    default:
                        Intent i=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:"+getPackageName()));
                        startActivity(i); return true;
                }
                try{ startActivity(new Intent(action)); }
                catch(Exception e){ startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                return true;
            }catch(Exception ignored){ return false; }
        }
        @JavascriptInterface public boolean openUrl(String url){
            try{
                if(url==null||!(url.startsWith("https://")||url.startsWith("http://")))return false;
                Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse(url));
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(i);
                return true;
            }catch(Exception ignored){ return false; }
        }
        // v3.24: JS 传入 JSON 数组形式的候选下载源(国内镜像优先、GitHub 原链兜底),
        // 也兼容旧版单个 URL 字符串。依次尝试,一条线路失败自动换下一条。
        private List<String> parseDownloadUrls(String urlOrJson){
            LinkedHashSet<String> set=new LinkedHashSet<>();
            try{
                String t=urlOrJson==null?"":urlOrJson.trim();
                if(t.startsWith("[")){
                    JSONArray arr=new JSONArray(t);
                    for(int i=0;i<arr.length();i++){
                        String u=arr.optString(i,"").trim();
                        if(u.startsWith("https://"))set.add(u);
                    }
                }else if(t.startsWith("https://")){
                    set.add(t);
                }
            }catch(Exception ignored){}
            return new ArrayList<>(set);
        }
        private String hostOf(String url){
            try{ String h=new URL(url).getHost(); return h==null?url:h; }
            catch(Exception e){ return url; }
        }
        private long downloadApkOnce(String url,File f)throws Exception{
            String cur=url;
            HttpURLConnection conn=null;
            for(int hop=0;hop<6;hop++){
                conn=(HttpURLConnection)new URL(cur).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent","MuseToolbox-Update");
                int code=conn.getResponseCode();
                if(code>=300&&code<400){
                    String loc=conn.getHeaderField("Location");
                    conn.disconnect();
                    if(loc==null)throw new Exception("重定向无地址");
                    cur=new URL(new URL(cur),loc).toString();
                    if(!cur.startsWith("https://"))throw new Exception("重定向非https");
                    continue;
                }
                if(code!=200)throw new Exception("HTTP "+code);
                break;
            }
            if(conn==null)throw new Exception("连接失败");
            long expected=conn.getContentLengthLong();
            long total=0; boolean pk=false;
            try(InputStream in=conn.getInputStream();
                FileOutputStream out=new FileOutputStream(f)){
                byte[] buf=new byte[65536]; int n;
                while((n=in.read(buf))>0){
                    if(total==0)pk=(n>=2&&buf[0]=='P'&&buf[1]=='K');
                    out.write(buf,0,n); total+=n;
                }
            } finally { conn.disconnect(); }
            if(!pk)throw new Exception("下载内容不是安装包");
            if(total<100000)throw new Exception("安装包不完整("+total+"字节)");
            if(expected>0&&total!=expected)
                throw new Exception("下载中断("+total+"/"+expected+"字节)");
            return total;
        }
        @JavascriptInterface public boolean downloadAndInstall(String urlOrJson){
            try{
                final List<String> urls=parseDownloadUrls(urlOrJson);
                if(urls.isEmpty())return false;
                // Android 8+ 需要用户允许本应用安装未知应用，先引导去开启
                if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
                    runOnUiThread(()->Toast.makeText(MainActivity.this,
                        "请先允许暮色工具箱安装应用，开启后回关于页再点检查更新",Toast.LENGTH_LONG).show());
                    try{
                        Intent i=new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:"+getPackageName()));
                        startActivity(i);
                    }catch(Exception ignored){}
                    return true;
                }
                runOnUiThread(()->Toast.makeText(MainActivity.this,
                    "正在下载最新安装包（国内镜像优先，共"+urls.size()+"条线路）…",Toast.LENGTH_SHORT).show());
                new Thread(()->{
                    File dir=new File(getCacheDir(),"share");
                    if(!dir.exists())dir.mkdirs();
                    String safe="暮色工具箱-update.apk";
                    File f=new File(dir,safe);
                    String lastErr="";
                    for(int i=0;i<urls.size();i++){
                        String url=urls.get(i);
                        try{
                            if(i>0){
                                final int line=i+1;
                                runOnUiThread(()->Toast.makeText(MainActivity.this,
                                    "上一条线路失败，正在换第"+line+"条线路下载…",Toast.LENGTH_SHORT).show());
                            }
                            downloadApkOnce(url,f);
                            Uri uri=new Uri.Builder().scheme("content")
                                .authority(getPackageName()+".fileprovider")
                                .appendPath("share").appendPath(safe).build();
                            runOnUiThread(()->{
                                try{
                                    Toast.makeText(MainActivity.this,
                                        "下载完成，正在打开安装…",Toast.LENGTH_SHORT).show();
                                    Intent in=new Intent(Intent.ACTION_VIEW);
                                    in.setDataAndType(uri,"application/vnd.android.package-archive");
                                    in.setClipData(ClipData.newUri(getContentResolver(),safe,uri));
                                    in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                        |Intent.FLAG_ACTIVITY_NEW_TASK);
                                    startActivity(in);
                                }catch(Exception e){
                                    Toast.makeText(MainActivity.this,
                                        "安装包已下载，但打开安装失败，请到关于页重试",Toast.LENGTH_LONG).show();
                                }
                            });
                            return;
                        }catch(Exception e){
                            lastErr=hostOf(url)+": "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());
                            try{ if(f.exists())f.delete(); }catch(Exception ignored){}
                        }
                    }
                    final String err=lastErr;
                    runOnUiThread(()->Toast.makeText(MainActivity.this,
                        "下载失败：已试"+urls.size()+"条线路（镜像+GitHub）仍未成功（"+err+"），请换个网络后到关于页重试",
                        Toast.LENGTH_LONG).show());
                }).start();
                return true;
            }catch(Exception ignored){ return false; }
        }

    }
}