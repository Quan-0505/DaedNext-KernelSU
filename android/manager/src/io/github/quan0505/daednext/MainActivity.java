package io.github.quan0505.daednext;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Native manager: module state is authoritative; no direct database writes. */
public final class MainActivity extends Activity {
    private final ModuleClient module = new ModuleClient();
    private final ApiClient api = new ApiClient(module);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout content, nav;
    private ScrollView scroll;
    private TextView pageTitle, notice, badge;
    private GlassGooseView connectionArt;
    private TextView heroTitle,heroDetail,networkName,networkPolicy,downloadValue,uploadValue,cpuValue,memoryValue,trafficScope;
    private TextView[] overviewValues;
    private TextView overviewState,overviewSample,overviewScope;
    private Button proxyToggle;
    private boolean proxySwitchPending,proxySwitchTarget;
    private AlertDialog formDialog;
    private JSONObject status, wifiConfig, metrics;
    private RuntimeMetricsFeed metricsFeed;
    private long metricsReceivedAt, lastStatusRead;
    private String mode = "blacklist";
    private EditText wifiNames;
    private Switch wifiEnabled, cellular;
    private final List<View> actions = new ArrayList<>();
    private boolean busy, foreground, reading, wifiDraft;
    private int page, generation, returnPage;
    private long detailGroupId;
    private JSONObject detailSection;
    private String detailKind;
    private JSONArray resourceGroups=new JSONArray();
    private Appearance appearance;
    private int ink, muted, background, card, border, accent;
    private final String[] pages = {"仪表盘", "节点", "订阅", "智联", "设置", "配置", "群组", "DNS", "路由", "资源", "运行概况"};
    private static final int REQ_QR_SCAN = 204;
    private static final int[] RESOURCE_PAGES={5,7,8,6,1,2};
    private static final String[] RESOURCE_NAMES={"配置","DNS","路由","群组","节点","订阅"};
    private static final String[] RESOURCE_HINTS={"运行参数与探测","上游解析与查询分流","规则顺序与流量出口","候选节点与优选策略","独立与订阅节点","订阅来源与自动更新"};
    private final Runnable ticker = new Runnable() { public void run() {
        if (foreground) {
            long now=SystemClock.elapsedRealtime();
            if(now-lastStatusRead>=6000){lastStatusRead=now;refreshStatus(false);}
            if(metrics!=null&&!freshMetrics()){metrics=null;if(page==0)updateDashboard();else if(page==10)updateMetricsPage();}
            main.postDelayed(this, 1000);
        }
    }};

    @Override protected void attachBaseContext(Context base){super.attachBaseContext(L10n.attach(base));}
    @Override public void onCreate(Bundle saved) {
        appearance=new Appearance(this); appearance.apply(this);
        super.onCreate(saved);
        metricsFeed=new RuntimeMetricsFeed(api,sample->{final long received=SystemClock.elapsedRealtime();main.post(()->{
            if(!foreground||isDestroyed()||(page!=0&&page!=10))return;
            metrics=sample;metricsReceivedAt=received;
            if(!busy&&!proxySwitchPending){if(page==0)updateDashboard();else updateMetricsPage();}
        });});
        ink=appearance.ink; muted=appearance.muted; background=appearance.background;
        card=appearance.card; border=appearance.border; accent=appearance.accent;
        appearance.bars(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1); root.setBackgroundColor(background);
        root.setFitsSystemWindows(true); setContentView(root);
        LinearLayout header = column(); header.setPadding(dp(24), dp(12), dp(24), dp(3));
        LinearLayout brandRow=row();
        TextView brand = text("DaedNext", 22, ink); brand.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        brandRow.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        badge=text("Root",10,muted);badge.setPadding(dp(10),dp(5),dp(10),dp(5));badge.setBackground(shape(card,20));brandRow.addView(badge);header.addView(brandRow);
        badge.setOnClickListener(v->{if(page>=5||page==1||page==2)onBackPressed();});
        pageTitle = text(L10n.tr("你的连接"), 31, ink); pageTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(-1,-2);titleParams.topMargin=dp(15);header.addView(pageTitle,titleParams);
        root.addView(header);
        notice = text(L10n.tr("正在连接本机服务…"), 11, muted); notice.setPadding(dp(24), dp(2), dp(24), dp(6)); root.addView(notice);
        scroll = new ScrollView(this); scroll.setFillViewport(true);
        content = column(); content.setPadding(dp(20), dp(4), dp(20), dp(16)); scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = row(); nav.setPadding(dp(5), dp(7), dp(5), dp(7)); nav.setBackground(shape(appearance.nav,28));
        LinearLayout.LayoutParams navParams=new LinearLayout.LayoutParams(-1,-2);navParams.setMargins(dp(18),dp(5),dp(18),dp(12));
        returnPage=saved==null?0:saved.getInt("returnPage",0);
        root.addView(nav,navParams); buildNav(); showPage(saved==null?0:saved.getInt("page",0));
    }
    @Override protected void onSaveInstanceState(Bundle out) { out.putInt("page",page);out.putInt("returnPage",returnPage); super.onSaveInstanceState(out); }
    @Override public void onBackPressed() {
        if(busy)return;
        if(page==9||page==10){showPage(0);return;}
        if(page==1||page==2){showPage(9);return;}
        if(page==6&&detailGroupId>0){showPage(6);return;}
        if((page==7||page==8)&&detailSection!=null){showPage(page);return;}
        if(page>=5){showPage(returnPage);return;}
        super.onBackPressed();
    }
    @Override protected void onResume() { super.onResume(); foreground = true;lastStatusRead=SystemClock.elapsedRealtime();refreshStatus(false);syncMetricsFeed();main.removeCallbacks(ticker); main.post(ticker); }
    @Override protected void onPause() { foreground = false;metricsFeed.stop();metrics=null;main.removeCallbacks(ticker);if(connectionArt!=null)connectionArt.stopMotion(); super.onPause(); }
    @Override protected void onDestroy() { metricsFeed.close();main.removeCallbacksAndMessages(null); worker.shutdownNow(); api.clear(); super.onDestroy(); }
    private void syncMetricsFeed(){if(metricsFeed==null)return;if(foreground&&(page==0||page==10))metricsFeed.start();else{metricsFeed.stop();metrics=null;}}
    private boolean freshMetrics(){
        if(metrics==null||SystemClock.elapsedRealtime()-metricsReceivedAt>5000)return false;
        try{long age=System.currentTimeMillis()-java.time.OffsetDateTime.parse(metrics.optString("updatedAt")).toInstant().toEpochMilli();return age>=-2000&&age<=5000;}
        catch(Exception invalid){return false;}
    }
    private boolean liveTraffic(){return freshMetrics()&&!ready().optBoolean("networkPolicyPaused")&&metrics.optBoolean("trafficAvailable");}
    private String rate(String key){String value=liveTraffic()?bytes(metrics.optDouble(key)):"—";return value.equals("—")?value:value+"/s";}

    private int dp(float n) { return (int)(n * getResources().getDisplayMetrics().density + .5f); }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(1); return v; }
    private LinearLayout row() { LinearLayout v = new LinearLayout(this); v.setOrientation(0); v.setBaselineAligned(false);v.setGravity(Gravity.CENTER_VERTICAL); return v; }
    private TextView text(String value, int size, int color) { TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color); t.setIncludeFontPadding(false);t.setLineSpacing(dp(3),1);t.setPadding(0, dp(3), 0, dp(3)); return t; }
    private GradientDrawable shape(int fill, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(fill); d.setCornerRadius(dp(radius)); d.setStroke(dp(1), border); return d; }
    private LinearLayout card(String title) {
        LinearLayout v = column(); v.setPadding(dp(18), dp(16), dp(18), dp(18)); v.setBackground(shape(card, 24));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(12); content.addView(v, p);
        if (!title.isEmpty()) { TextView t = text(title, 17, ink); t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); v.addView(t); }
        return v;
    }
    private void hint(LinearLayout parent, String value) { parent.addView(text(value, 13, muted)); }
    private Button button(LinearLayout parent, String title, boolean primary, Runnable action) {
        Button b = new Button(this); b.setText(title); b.setTextSize(14); b.setAllCaps(false);
        b.setMinHeight(0);b.setMinimumHeight(0);b.setPadding(dp(12),0,dp(12),0);b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setStateListAnimator(null);
        b.setTextColor(primary ? appearance.primaryInk : ink);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(appearance.light?0x143f315d:0x18ffffff),shape(primary ? appearance.primary : appearance.control, 28),null));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(49)); p.topMargin = dp(10); parent.addView(b, p);
        b.setEnabled(!busy); b.setOnClickListener(v -> { if (!busy) action.run(); }); actions.add(b); return b;
    }
    private Button[] paired(LinearLayout parent,String left,Runnable first,String right,Runnable second) {
        LinearLayout line=row();line.setGravity(Gravity.TOP);parent.addView(line);
        Button a=button(line,left,false,first),b=button(line,right,false,second);
        LinearLayout.LayoutParams pa=new LinearLayout.LayoutParams(0,dp(48),1);pa.topMargin=dp(8);pa.rightMargin=dp(5);a.setLayoutParams(pa);
        LinearLayout.LayoutParams pb=new LinearLayout.LayoutParams(0,dp(48),1);pb.topMargin=dp(8);pb.leftMargin=dp(5);b.setLayoutParams(pb);
        return new Button[]{a,b};
    }
    private void buildNav() {
        nav.removeAllViews();
        int[] destinations={0,9,3,4},icons={0,8,3,4};String[] labels={L10n.tr("首页"),L10n.tr("资源"),L10n.tr("智联"),L10n.tr("设置")};
        for (int i=0;i<destinations.length;i++) {
            final int index=destinations[i];boolean selected=index==page||(index==0&&page==10)||(index==9&&(page==1||page==2||(page>=5&&page<=9)));LinearLayout item=column(); item.setGravity(Gravity.CENTER); item.setPadding(0,dp(3),0,dp(3));
            android.widget.FrameLayout iconFrame=new android.widget.FrameLayout(this);
            DreamNavIconView icon=new DreamNavIconView(this,icons[i],selected,appearance.light);
            android.widget.FrameLayout.LayoutParams iconParams=new android.widget.FrameLayout.LayoutParams(-1,-1,Gravity.CENTER);iconFrame.addView(icon,iconParams);
            item.addView(iconFrame,new LinearLayout.LayoutParams(dp(52),dp(38)));
            TextView label=text(labels[i],10,selected?ink:muted);
            label.setGravity(Gravity.CENTER);
            item.addView(label,new LinearLayout.LayoutParams(-1,-2));
            item.setContentDescription(labels[i]); item.setOnClickListener(v -> {
                if (busy || index==page) return;
                if (page==3 && wifiDraft) new AlertDialog.Builder(this).setTitle(L10n.tr("尚未保存 Wi-Fi 设置"))
                    .setMessage(L10n.tr("离开将放弃当前修改。"))
                    .setPositiveButton(L10n.tr("离开"),(d,w)->showPage(index)).setNegativeButton(L10n.tr("继续编辑"),null).show();
                else showPage(index);
            }); nav.addView(item,new LinearLayout.LayoutParams(0,-2,1));
        }
    }
    private void showPage(int target) {
        page=target; generation++; actions.clear(); content.removeAllViews(); pageTitle.setText(page==0?L10n.tr("你的连接"):L10n.tr(pages[page])); buildNav(); wifiDraft=false;
        syncMetricsFeed();
        detailGroupId=0;detailSection=null;detailKind=null;badge.setText(page>=5||page==1||page==2?L10n.tr("‹ 返回"):"Root");
        if (page==0) dashboard();
        else if (page==1) loadNodes();
        else if (page==2) loadSubscriptions();
        else if (page==3) loadWifi();
        else if(page==4)settings();
        else if(page==5)loadConfigs();
        else if(page==6)loadGroups();
        else if(page==7||page==8)loadSections(page==7?"dns":"routings");
        else if(page==10)loadMetricsPage();
        else loadResourceHub();
        scroll.post(()->scroll.scrollTo(0,0));
        content.setAlpha(0);content.animate().alpha(1).setDuration(180).start();
    }
    private void error(Exception error) {
        String message=L10n.tr(error.getMessage()); if (message==null || message.isEmpty()) message=L10n.tr("操作失败，请检查服务状态");
        if(message.contains("no user-defined routing outbound with a resolvable node link was found")) {
            notice.setText(L10n.tr("代理出口尚未配置完成"));notice.setTextColor(appearance.danger);
            new AlertDialog.Builder(this).setTitle(L10n.tr("请先配置代理出口"))
                .setMessage(L10n.tr("节点已导入，并不代表已接入代理路由。\n\n1. 资源 → 群组 → proxy → 管理成员，添加要使用的节点（或关联订阅）。\n2. 资源 → 路由，编辑当前已选方案，把兜底出口设为 proxy，或添加指向该群组的代理规则。\n3. 资源 → 配置 → 应用当前配置。\n\n若群组使用固定策略，请只保留一个候选节点。本提示不会自动修改你的节点、群组或路由。"))
                .setPositiveButton(L10n.tr("配置群组"),(dialog,which)->openWorkspace(6))
                .setNeutralButton(L10n.tr("配置路由"),(dialog,which)->openWorkspace(8))
                .setNegativeButton(L10n.tr("稍后处理"),null).show();return;
        }
        notice.setText(message); notice.setTextColor(appearance.danger);
        new AlertDialog.Builder(this).setTitle(L10n.tr("需要处理")).setMessage(message).setPositiveButton(L10n.tr("知道了"),null).show();
    }
    interface Job<T> { T run() throws Exception; }
    interface Done<T> { void accept(T value) throws Exception; }
    private <T> void task(String label, Job<T> job, Done<T> done) {
        if (busy) return; busy=true; notice.setText(label); notice.setTextColor(accent);
        for(View v:actions)v.setEnabled(false);
        int epoch=generation;
        worker.execute(()->{
            T result=null; Exception failure=null; try { result=job.run(); } catch(Exception e) { failure=e; }
            final T value=result; final Exception problem=failure;
            main.post(()->{ if(isFinishing() || isDestroyed())return;
                busy=false; for(View v:actions)v.setEnabled(true);
                if(problem!=null) { if(proxySwitchPending){proxySwitchPending=false;if(connectionArt!=null)connectionArt.commit(ready().optBoolean("runtimeRequired"),ready().optBoolean("networkPolicyPaused"));updateDashboard();}error(problem); return; }
                if(formDialog!=null){formDialog.dismiss();formDialog=null;}
                notice.setText(L10n.tr("已与本机服务同步")); notice.setTextColor(muted);
                if(epoch==generation)try{done.accept(value);}catch(Exception e){error(e);}
            });
        });
    }
    private void refreshStatus(boolean force) {
        if(busy || reading)return; reading=true; final int epoch=generation,selectedPage=page;
        worker.execute(()->{
            JSONObject value=null;Exception failure=null;
            try { value=module.status(); } catch(Exception e){failure=e;}
            JSONObject result=value; Exception problem=failure;
            main.post(()->{reading=false;if(isFinishing()||isDestroyed())return;
                if(proxySwitchPending)return;
                if(problem!=null){ if(page==10&&epoch==generation){metrics=null;updateMetricsPage();}notice.setText(problem.getMessage()); notice.setTextColor(appearance.danger); if(force)error(problem); return; }
                boolean firstStatus=status==null;
                status=result;
                notice.setText(serviceOn()?L10n.tr("本机服务已连接"):L10n.tr("后台服务未启动"));notice.setTextColor(muted);
                if(page==0 && epoch==generation && !busy)updateDashboard();
                else if(page==10 && epoch==generation && !busy)updateMetricsPage();
                else if(page==4 && firstStatus && epoch==generation && !busy){content.removeAllViews();actions.clear();settings();}
            });
        });
    }
    private JSONObject ready() { return status==null?new JSONObject():status.optJSONObject("readiness")==null?new JSONObject():status.optJSONObject("readiness"); }
    private boolean serviceOn() { return status!=null && !status.isNull("pid"); }
    private void dashboard() {
        JSONObject r=ready(); boolean wanted=r.optBoolean("runtimeRequired"), active=r.optBoolean("runtimeRunning"), bypass=r.optBoolean("networkPolicyPaused");
        LinearLayout hero=column();hero.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams heroParams=new LinearLayout.LayoutParams(-1,-2);heroParams.bottomMargin=dp(18);content.addView(hero,heroParams);
        connectionArt=new GlassGooseView(this,wanted,bypass,appearance.light);connectionArt.setMotionFinished(this::updateDashboard);
        hero.addView(connectionArt,new LinearLayout.LayoutParams(-1,dp(190)));
        String state=status==null?L10n.tr("等待连接"):!serviceOn()?L10n.tr("服务未启动"):bypass&&wanted?L10n.tr("已自动直连"):active?L10n.tr("代理运行中"):wanted?L10n.tr("正在恢复连接"):L10n.tr("代理已暂停");
        heroTitle=text(state,29,ink);heroTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));heroTitle.setGravity(Gravity.CENTER);hero.addView(heroTitle);
        heroDetail=text("",13,muted);heroDetail.setMinLines(2);heroDetail.setGravity(Gravity.CENTER);LinearLayout.LayoutParams detailParams=new LinearLayout.LayoutParams(-1,-2);detailParams.topMargin=dp(6);detailParams.bottomMargin=dp(10);hero.addView(heroDetail,detailParams);
        proxyToggle=button(hero,wanted?L10n.tr("暂停代理"):L10n.tr("启用代理"),true,this::toggleProxy);
        LinearLayout resources=row();LinearLayout.LayoutParams resourcesParams=new LinearLayout.LayoutParams(-1,-2);resourcesParams.bottomMargin=dp(8);content.addView(resources,resourcesParams);
        cpuValue=metric(resources,L10n.tr("CPU 占用"),"—",appearance.light?0xff397c76:0xff8fcac1,true);
        memoryValue=metric(resources,L10n.tr("内存占用"),"—",appearance.light?0xff80643d:0xffdcc394,false);

        LinearLayout rates=row();LinearLayout.LayoutParams ratesParams=new LinearLayout.LayoutParams(-1,-2);ratesParams.bottomMargin=dp(12);content.addView(rates,ratesParams);
        downloadValue=metric(rates,L10n.tr("下载速度"),"—",appearance.light?0xff405d97:0xffb8c8ff,true);
        uploadValue=metric(rates,L10n.tr("上传速度"),"—",appearance.light?0xff795399:0xffd0b7fb,false);
        trafficScope=text("",10,muted);trafficScope.setPadding(dp(3),0,dp(3),dp(12));content.addView(trafficScope);

        LinearLayout network=card("");JSONObject w=status==null?null:status.optJSONObject("wifiPolicy");
        LinearLayout networkRow=row();network.addView(networkRow);
        android.widget.FrameLayout wifiIcon=new android.widget.FrameLayout(this);wifiIcon.setBackground(shape(appearance.control,15));
        wifiIcon.addView(new NavIconView(this,3,accent),new android.widget.FrameLayout.LayoutParams(dp(25),dp(25),Gravity.CENTER));
        networkRow.addView(wifiIcon,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout networkText=column();LinearLayout.LayoutParams networkParams=new LinearLayout.LayoutParams(0,-2,1);networkParams.leftMargin=dp(13);networkRow.addView(networkText,networkParams);
        String iface=status==null?"":status.optString("interface");
        String name=w!=null&&!w.isNull("ssid")?w.optString("ssid"):iface.startsWith("wlan")?"Wi-Fi":iface.startsWith("rmnet")?L10n.tr("移动数据"):L10n.tr("当前网络");
        networkName=text(name,18,ink);networkText.addView(networkName);networkPolicy=text("",13,muted);networkText.addView(networkPolicy);
        TextView chevron=text("›",25,muted);networkRow.addView(chevron);network.setContentDescription(L10n.tr("网络策略"));
        network.setOnClickListener(v->{if(!busy)showPage(3);});actions.add(network);

        LinearLayout advanced=card("");LinearLayout advancedRow=row();advanced.addView(advancedRow);
        LinearLayout advancedText=column();advancedRow.addView(advancedText,new LinearLayout.LayoutParams(0,-2,1));
        advancedText.addView(text(L10n.tr("高级管理面板"),16,ink));hint(advancedText,L10n.tr("策略组、DNS 与路由规则"));advancedRow.addView(text("↗",22,muted));
        advanced.setOnClickListener(v->{if(!busy)panel("/");});actions.add(advanced);
        button(content,L10n.tr("查看运行概况"),false,()->showPage(10));
        if(status==null)button(content,L10n.tr("连接模块 / 申请 Root 授权"),false,()->refreshStatus(true));
        updateDashboard();
        fitHomeMetrics(rates);
    }
    private void fitHomeMetrics(LinearLayout lastRow){
        final int epoch=generation;final GlassGooseView art=connectionArt;
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            public boolean onPreDraw(){
                if(page!=0||epoch!=generation||art!=connectionArt){scroll.getViewTreeObserver().removeOnPreDrawListener(this);return true;}
                int overflow=lastRow.getBottom()+dp(6)-scroll.getHeight();
                LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)art.getLayoutParams();
                if(overflow>0&&p.height>dp(88)){p.height=Math.max(dp(88),p.height-overflow);art.setLayoutParams(p);return false;}
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);return true;
            }
        });
    }
    private void updateDashboard(){
        if(page!=0||connectionArt==null||heroTitle==null)return;
        JSONObject r=ready(),w=status==null?null:status.optJSONObject("wifiPolicy");boolean wanted=r.optBoolean("runtimeRequired"),active=r.optBoolean("runtimeRunning"),bypass=r.optBoolean("networkPolicyPaused");
        connectionArt.sync(wanted,bypass);
        heroTitle.setText(proxySwitchPending?(proxySwitchTarget?L10n.tr("正在启用代理"):L10n.tr("正在暂停代理")):status==null?L10n.tr("等待连接"):!serviceOn()?L10n.tr("服务未启动"):bypass&&wanted?L10n.tr("已自动直连"):active?L10n.tr("代理运行中"):wanted?L10n.tr("正在恢复连接"):L10n.tr("代理已暂停"));
        heroDetail.setText(proxySwitchPending?L10n.tr("正在与本机服务同步…"):bypass&&wanted?L10n.tr("当前 Wi-Fi 使用上游网络\n离开后，手机代理会自动接管。"):active?L10n.tr("连接已由 DaedNext 接管\n按你的规则，自由切换出口。"):L10n.tr("保留你的节点与规则\n启用后，按网络策略自动连接。"));
        proxyToggle.setText(proxySwitchPending?L10n.tr("正在切换…"):wanted?L10n.tr("暂停代理"):L10n.tr("启用代理"));proxyToggle.setEnabled(!busy&&!proxySwitchPending&&!connectionArt.isAnimating()&&status!=null);
        String iface=status==null?"":status.optString("interface");networkName.setText(w!=null&&!w.isNull("ssid")?w.optString("ssid"):iface.startsWith("wlan")?"Wi-Fi":iface.startsWith("rmnet")?L10n.tr("移动数据"):L10n.tr("当前网络"));
        networkPolicy.setText(w==null?L10n.tr("等待网络策略"):w.optBoolean("enabled")?(w.optString("mode").equals("blacklist")?L10n.tr("黑名单"):L10n.tr("白名单"))+" · "+(w.optBoolean("direct")?L10n.tr("手机直连"):L10n.tr("使用代理")):L10n.tr("按现有规则连接"));
        downloadValue.setText(rate("downloadRate"));uploadValue.setText(rate("uploadRate"));
        double cpu=freshMetrics()?metrics.optDouble("cpuUsagePercent"):Double.NaN;
        cpuValue.setText(Double.isNaN(cpu)||Double.isInfinite(cpu)||cpu<0?"—":String.format(Locale.ROOT,"%.1f%%",cpu));
        memoryValue.setText(freshMetrics()?bytes(metrics.optDouble("rssBytes")):"—");
        trafficScope.setText(bypass&&wanted?L10n.tr("仅统计本机服务；直连 Wi-Fi 的上游流量不计入。"):L10n.tr("代理流量 · 不含直连测速；CPU 单核 100%。"));
    }
    private void toggleProxy(){
        if(busy||proxySwitchPending||connectionArt==null||connectionArt.isAnimating()||status==null)return;
        boolean enable=!ready().optBoolean("runtimeRequired");proxySwitchPending=true;proxySwitchTarget=enable;connectionArt.beginSwitch(enable);updateDashboard();
        task(enable?L10n.tr("正在启用代理…"):L10n.tr("正在暂停代理…"),()->{
            JSONObject result=new JSONObject();
            try{if(!serviceOn())module.command("start");api.post(enable?"runtime/reload":"runtime/stop",new JSONObject());result.put("status",module.status());}
            catch(Exception problem){result.put("error",problem.getMessage()==null?L10n.tr("切换失败"):problem.getMessage());try{result.put("status",module.status());}catch(Exception ignored){}}
            return result;
        },result->{
            status=result.optJSONObject("status");proxySwitchPending=false;
            connectionArt.commit(ready().optBoolean("runtimeRequired"),ready().optBoolean("networkPolicyPaused"));updateDashboard();
            if(result.has("error")){error(new Exception(result.getString("error")+(status==null?L10n.tr("；当前状态待确认，请刷新后查看"):"")));if(status==null)refreshStatus(false);}
        });
    }
    private TextView metric(LinearLayout parent,String label,String value,int color,boolean first){
        LinearLayout box=column();box.setPadding(dp(17),dp(16),dp(12),dp(16));box.setBackground(shape(card,22));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);if(first)params.rightMargin=dp(5);else params.leftMargin=dp(5);parent.addView(box,params);
        box.addView(text(label,11,muted));TextView number=text(value,22,color);number.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));number.setMaxLines(1);number.setAutoSizeTextTypeUniformWithConfiguration(12,22,1,android.util.TypedValue.COMPLEX_UNIT_SP);box.addView(number,new LinearLayout.LayoutParams(-1,dp(37)));return number;
    }
    private LinearLayout overviewRow(){
        LinearLayout line=row();LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(10);content.addView(line,p);return line;
    }
    private void loadMetricsPage(){
        LinearLayout summary=card("");LinearLayout heading=row();summary.addView(heading);
        android.widget.FrameLayout icon=new android.widget.FrameLayout(this);icon.setBackground(shape(appearance.selected,15));
        icon.addView(new NavIconView(this,4,accent),new android.widget.FrameLayout.LayoutParams(dp(25),dp(25),Gravity.CENTER));heading.addView(icon,new LinearLayout.LayoutParams(dp(46),dp(46)));
        LinearLayout label=column();LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.leftMargin=dp(13);heading.addView(label,lp);
        overviewState=text(L10n.tr("正在读取运行状态"),18,ink);label.addView(overviewState);overviewSample=text(L10n.tr("等待本机采样"),11,muted);label.addView(overviewSample);
        hint(summary,L10n.tr("数据来自本机服务，仅在前台每 6 秒刷新。"));
        TextView resourceLabel=text(L10n.tr("服务资源"),14,muted);resourceLabel.setPadding(dp(3),dp(8),0,dp(9));content.addView(resourceLabel);
        overviewValues=new TextView[6];LinearLayout resources=overviewRow();
        overviewValues[0]=metric(resources,L10n.tr("CPU 占用"),"—",appearance.light?0xff397c76:0xff8fcac1,true);
        overviewValues[1]=metric(resources,L10n.tr("常驻内存"),"—",appearance.light?0xff80643d:0xffdcc394,false);
        TextView flowLabel=text(L10n.tr("代理流量"),14,muted);flowLabel.setPadding(dp(3),dp(8),0,dp(9));content.addView(flowLabel);
        LinearLayout rates=overviewRow();overviewValues[2]=metric(rates,L10n.tr("当前下载"),"—",appearance.light?0xff405d97:0xffb8c8ff,true);overviewValues[3]=metric(rates,L10n.tr("当前上传"),"—",appearance.light?0xff795399:0xffd0b7fb,false);
        LinearLayout totals=overviewRow();overviewValues[4]=metric(totals,L10n.tr("累计下载"),"—",ink,true);overviewValues[5]=metric(totals,L10n.tr("累计上传"),"—",ink,false);
        LinearLayout notes=card(L10n.tr("统计范围"));overviewScope=text("",12,muted);notes.addView(overviewScope);
        button(content,L10n.tr("刷新运行数据"),false,()->refreshStatus(true));
        updateMetricsPage();refreshStatus(false);
    }
    private void updateMetricsPage(){
        if(page!=10||overviewValues==null)return;
        JSONObject r=ready();boolean bypass=r.optBoolean("networkPolicyPaused")&&r.optBoolean("runtimeRequired");
        overviewState.setText(status==null?L10n.tr("等待连接"):!serviceOn()?L10n.tr("服务未启动"):bypass?L10n.tr("Wi-Fi 自动直连"):r.optBoolean("runtimeRunning")?L10n.tr("代理运行中"):r.optBoolean("runtimeRequired")?L10n.tr("正在恢复连接"):L10n.tr("代理已暂停"));
        String sampled=freshMetrics()?metrics.optString("updatedAt",""):"";
        try{sampled=java.time.OffsetDateTime.parse(sampled).atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss",Locale.getDefault()));}catch(Exception ignored){sampled="";}
        overviewSample.setText(sampled.isEmpty()?L10n.tr("暂未取得运行采样"):L10n.tr("最近采样 · ")+sampled);
        overviewValues[0].setText(percent(freshMetrics()?metrics.optDouble("cpuUsagePercent"):Double.NaN));
        String[] keys={"rssBytes","downloadRate","uploadRate","downloadTotal","uploadTotal"};
        for(int i=0;i<keys.length;i++){String value=bytes(freshMetrics()?metrics.optDouble(keys[i]):Double.NaN);overviewValues[i+1].setText(i==1||i==2?rate(keys[i]):value);}
        overviewScope.setText(L10n.tr("CPU 与内存仅统计 DaedNext 服务，不含其他应用。\n\n")+L10n.tr("CPU 单核满载为 100%，多核并行可超过 100%。\n\n")+(bypass?L10n.tr("当前 Wi-Fi 自动直连，上游代理流量不计入这里。"):L10n.tr("流量只含代理转发，不含直连。测速常用 Mbps，本页使用 MB/s，约 8 Mbps = 1 MB/s。"))+L10n.tr("\n\n每秒接收本机采样；数据过期或不可用时显示 —。离开指标页面或 App 后断开采样订阅。"));
    }
    private static String percent(double value){return Double.isNaN(value)||Double.isInfinite(value)||value<0?"—":String.format(Locale.ROOT,"%.1f%%",value);}
    private static String bytes(double n) { if(Double.isNaN(n)||Double.isInfinite(n)||n<0)return "—"; if(n<1024)return String.format(Locale.ROOT,"%.0f B",n);if(n<1048576)return String.format(Locale.ROOT,"%.1f KB",n/1024);if(n<1073741824)return String.format(Locale.ROOT,"%.1f MB",n/1048576);return String.format(Locale.ROOT,"%.2f GB",n/1073741824); }
    private void panel(String path) { Intent intent=new Intent(this,PanelActivity.class);intent.putExtra("path",path);startActivity(intent); }
    private void openWorkspace(int target){returnPage=page==9?9:page<5?page:9;showPage(target);}
    private int resourceIcon(int index){return new int[]{4,5,6,7,1,2}[index];}
    private int resourceColor(int index){return appearance.light?new int[]{0xff6352a3,0xff3e7d78,0xff486e9f,0xff805d86,0xff6070a3,0xff91734a}[index]:new int[]{0xffb4aeff,0xff8fcac1,0xff9bb8e5,0xffd1b0d8,0xffabb5e5,0xffdcc394}[index];}
    private void resourceHeading(int index,String note){
        LinearLayout c=card("");LinearLayout title=row();c.addView(title);
        title.addView(new NavIconView(this,resourceIcon(index),resourceColor(index)),new LinearLayout.LayoutParams(dp(27),dp(27)));
        TextView name=text(L10n.tr(RESOURCE_NAMES[index])+L10n.tr("管理"),22,ink);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.leftMargin=dp(12);title.addView(name,p);hint(c,note);
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_QR_SCAN && resultCode == RESULT_OK && data != null) {
            String raw = data.getStringExtra(QrScanActivity.EXTRA_RESULT);
            if (raw != null && !raw.trim().isEmpty()) handleScanResult(raw.trim());
        }
    }
    private void openQrScanner(String mode) {
        if (busy) return;
        Intent intent = new Intent(this, QrScanActivity.class);
        intent.putExtra(QrScanActivity.EXTRA_MODE, mode);
        startActivityForResult(intent, REQ_QR_SCAN);
    }
    private void handleScanResult(String raw) {
        ScanPayload payload = ScanPayload.parse(raw);
        if (payload.kind == ScanPayload.KIND_NODES) {
            importNodes(payload.joinedNodes());
            return;
        }
        if (payload.kind == ScanPayload.KIND_SUBSCRIPTION) {
            subscriptionForm(null, payload.suggestedName, payload.subscriptionUrl);
            return;
        }
        String preview = raw.length() > 160 ? raw.substring(0, 160) + "…" : raw;
        new AlertDialog.Builder(this)
            .setTitle(L10n.tr("未识别为标准节点或订阅"))
            .setMessage(L10n.tr("扫码内容：\n") + preview + L10n.tr("\n\n请选择导入方式："))
            .setPositiveButton(L10n.tr("作为节点导入"), (d, w) -> importNodes(raw))
            .setNeutralButton(L10n.tr("作为订阅添加"), (d, w) -> subscriptionForm(null, "", raw))
            .setNegativeButton(L10n.tr("取消"), null)
            .show();
    }
    private void loadResourceHub(){
        TextView introduction=text(L10n.tr("配置、解析与出口，一处管理。"),13,muted);introduction.setPadding(dp(3),dp(1),dp(3),dp(12));content.addView(introduction);
        LinearLayout scanCard=card(L10n.tr("扫码快速添加"));
        hint(scanCard,L10n.tr("支持相机扫码或相册识图，自动区分节点链接与订阅地址。"));
        button(scanCard,L10n.tr("扫码添加节点 / 订阅"),true,()->openQrScanner("auto"));
        LinearLayout gridRow=null;
        for(int i=0;i<RESOURCE_NAMES.length;i++){
            if(i%2==0){gridRow=row();gridRow.setGravity(Gravity.TOP);content.addView(gridRow);}
            final int index=i;LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(14));c.setBackground(shape(card,24));c.setMinimumHeight(dp(148));LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-1,1);cp.bottomMargin=dp(12);if(i%2==0)cp.rightMargin=dp(6);else cp.leftMargin=dp(6);gridRow.addView(c,cp);
            LinearLayout line=row();c.addView(line);
            FrameLayout symbol=new FrameLayout(this);symbol.setBackground(shape(appearance.control,15));symbol.addView(new NavIconView(this,resourceIcon(i),resourceColor(i)),new FrameLayout.LayoutParams(dp(25),dp(25),Gravity.CENTER));line.addView(symbol,new LinearLayout.LayoutParams(dp(42),dp(42)));
            TextView count=text("—",13,muted);count.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);count.setTag("resource-count-"+i);line.addView(count,new LinearLayout.LayoutParams(0,-2,1));
            TextView title=text(L10n.tr(RESOURCE_NAMES[i])+(L10n.english()?"":"  ›"),L10n.english()?16:18,ink);title.setPadding(0,dp(13),0,dp(4));c.addView(title);c.addView(text(L10n.tr(RESOURCE_HINTS[i]),11,muted));
            c.setContentDescription(L10n.tr(RESOURCE_NAMES[i]));c.setOnClickListener(v->{if(!busy)openWorkspace(RESOURCE_PAGES[index]);});actions.add(c);
        }
        task(L10n.tr("正在读取资源概况…"),()->{
            String[] endpoints={"configs?summary=true","dns?summary=true","routings?summary=true","groups?summary=true","nodes","subscriptions"};int[] counts=new int[6];
            for(int i=0;i<endpoints.length;i++)counts[i]=items(api.get(endpoints[i])).length();counts[4]+=items(api.get("nodes?independent=false")).length();return counts;
        },counts->{for(int i=0;i<counts.length;i++){TextView view=content.findViewWithTag("resource-count-"+i);if(view!=null)view.setText(String.format(Locale.ROOT,"%02d",counts[i]));}});
    }
    private JSONArray items(JSONObject j) { JSONArray a=j.optJSONArray("items");return a==null?new JSONArray():a; }
    private void loadNodes() {
        resourceHeading(4,L10n.tr("查看协议与延迟，管理独立和订阅节点。"));
        LinearLayout tools=card("");hint(tools,L10n.tr("导入节点、查看延迟，使用策略组管理代理出口。"));
        paired(tools,L10n.tr("扫码导入"),()->openQrScanner("nodes"),L10n.tr("导入节点链接"),()->importNodes(""));
        paired(tools,L10n.tr("节点批量操作"),()->inspector("nodes"),L10n.tr("策略组"),()->openWorkspace(6));
        button(tools,L10n.tr("刷新节点 / 延迟"),false,()->showPage(1));
        task(L10n.tr("正在读取节点…"),()->{
            JSONArray all=items(api.get("nodes")), subscribed=items(api.get("nodes?independent=false"));
            for(int i=0;i<subscribed.length();i++)all.put(subscribed.get(i));
            JSONObject result=new JSONObject();result.put("nodes",all);result.put("latencies",api.get("nodes/latencies"));return result;
        },result->{
            JSONArray all=result.getJSONArray("nodes"), latencies=items(result.getJSONObject("latencies"));
            Map<Long,JSONObject> latencyMap=new HashMap<>();for(int i=0;i<latencies.length();i++){JSONObject l=latencies.getJSONObject(i);latencyMap.put(l.optLong("id"),l);}
            if(all.length()==0)hint(card(L10n.tr("还没有节点")),L10n.tr("导入节点，或前往“订阅”添加订阅地址。"));
            for(int i=0;i<all.length();i++) {
                JSONObject node=all.getJSONObject(i); LinearLayout c=card(node.optString("name",L10n.tr("未命名节点")));
                hint(c,node.optString("protocol","—").toUpperCase(Locale.ROOT)+" · "+(node.isNull("subscriptionId")?L10n.tr("独立节点"):L10n.tr("订阅节点")));
                JSONObject latency=latencyMap.get(node.optLong("id"));
                hint(c,latency==null?L10n.tr("尚无延迟记录"):latency.optBoolean("alive")?L10n.tr("延迟 ")+latency.optString("latencyMs","—")+" ms":L10n.tr("最近探测未通过"));
                paired(c,L10n.tr("测速"),()->task(L10n.tr("已提交节点测速…"),()->api.post("nodes/latencies",new JSONObject().put("nodeIds",new JSONArray().put(node.getLong("id")))),j->Toast.makeText(this,L10n.tr("测速在模块中执行，稍后点击刷新查看结果"),Toast.LENGTH_LONG).show()),
                    L10n.tr("管理节点"),()->new AlertDialog.Builder(this).setTitle(node.optString("name"))
                    .setItems(new String[]{L10n.tr("编辑名称与链接"),L10n.tr("删除节点")},(d,index)->{if(index==0)editNode(node);else confirm(L10n.tr("删除节点"),L10n.tr("将从模块中删除该节点。"),()->task(L10n.tr("正在删除…"),()->api.delete("nodes/"+node.optLong("id")),j->showPage(1)));}).show());
            }
            hint(card(L10n.tr("共 ")+all.length()+L10n.tr(" 个节点")),L10n.tr("在群组页管理节点归属与自动优选策略。"));
        });
    }
    private EditText field(LinearLayout parent,String label,String value,boolean multiline,boolean secret) {
        hint(parent,label);EditText input=new EditText(this);input.setTextColor(ink);input.setTextSize(15);input.setText(value);input.setHintTextColor(muted);
        input.setInputType(InputType.TYPE_CLASS_TEXT|(multiline?InputType.TYPE_TEXT_FLAG_MULTI_LINE:secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        input.setBackground(shape(appearance.light?0xfff1eff5:0xff22232d,16));input.setPadding(dp(13),dp(13),dp(13),dp(13));
        input.setMinLines(multiline?3:1);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(6);params.bottomMargin=dp(12);parent.addView(input,params);return input;
    }
    private void form(String title,LinearLayout fields,Runnable save) {
        ScrollView scroll=new ScrollView(this);scroll.addView(fields);
        formDialog=new AlertDialog.Builder(this).setTitle(title).setView(scroll).setNegativeButton(L10n.tr("取消"),null).setPositiveButton(L10n.tr("保存"),null).create();
        formDialog.setOnShowListener(d->formDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(!busy)save.run();}));
        formDialog.show();
        formDialog.getWindow().setBackgroundDrawable(shape(card,26));
    }
    private LinearLayout formFields() { LinearLayout v=column();v.setPadding(dp(22),dp(8),dp(22),dp(8));return v; }
    private void importNodes(String prefill) {
        LinearLayout fields=formFields();EditText links=field(fields,L10n.tr("每行一个节点链接"),prefill==null?"":prefill,true,false);
        links.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        form(L10n.tr("导入节点"),fields,()->task(L10n.tr("正在导入节点…"),()->{
            JSONArray args=new JSONArray();for(String line:links.getText().toString().split("\\r?\\n"))if(!line.trim().isEmpty()){
                if(!line.trim().matches("[A-Za-z][A-Za-z0-9+.-]*://.+"))throw new Exception(L10n.tr("请粘贴完整节点链接，每行一个"));
                args.put(new JSONObject().put("link",line.trim()));
            }
            if(args.length()==0)throw new Exception(L10n.tr("请填写节点链接"));return api.post("nodes",new JSONObject().put("args",args));
        },j->{
            JSONArray results=items(j);int imported=0;
            for(int i=0;i<results.length();i++)if(results.getJSONObject(i).optJSONObject("node")!=null)imported++;
            int failed=results.length()-imported;showPage(1);
            String summary=L10n.tr("已导入 ")+imported+L10n.tr(" 个节点")+(failed>0?"，"+failed+L10n.tr(" 个链接未能导入，请检查格式。"):"。");
            new AlertDialog.Builder(this).setTitle(L10n.tr("导入结果")).setMessage(summary).setPositiveButton(L10n.tr("完成"),null).show();
        }));
    }
    private void editNode(JSONObject node) {
        LinearLayout fields=formFields();EditText name=field(fields,L10n.tr("节点名称"),node.optString("name"),false,false);
        EditText link=field(fields,L10n.tr("节点链接（包含凭据）"),node.optString("link"),false,true);
        form(L10n.tr("编辑节点"),fields,()->task(L10n.tr("正在保存节点…"),()->api.patch("nodes/"+node.optLong("id"),new JSONObject().put("tag",name.getText().toString()).put("link",link.getText().toString())),j->showPage(1)));
    }
    private void loadSubscriptions() {
        resourceHeading(5,L10n.tr("让节点来源井然有序，更新与管理更从容。"));
        LinearLayout tools=card(L10n.tr("订阅管理"));hint(tools,L10n.tr("添加和更新订阅，集中管理你的代理节点。"));
        paired(tools,L10n.tr("扫码添加"),()->openQrScanner("subscription"),L10n.tr("添加订阅"),()->subscriptionForm(null,"",""));
        button(tools,L10n.tr("刷新列表"),false,()->showPage(2));
        task(L10n.tr("正在读取订阅…"),()->api.get("subscriptions"),j->{
            JSONArray list=items(j);if(list.length()==0)hint(card(L10n.tr("还没有订阅")),L10n.tr("添加自己的 HTTP 或 HTTPS 订阅地址。"));
            for(int i=0;i<list.length();i++) {
                JSONObject sub=list.getJSONObject(i);LinearLayout c=card(sub.optString("tag","").isEmpty()?L10n.tr("订阅 #")+sub.optLong("id"):sub.optString("tag"));
                hint(c,sub.optInt("nodeCount")+L10n.tr(" 个节点 · ")+(sub.optBoolean("cronEnable")?L10n.tr("自动更新已开启"):L10n.tr("手动更新")));
                hint(c,L10n.tr("最近更新  ")+localTime(sub.optString("updatedAt","")));
                button(c,L10n.tr("更新订阅"),true,()->task(L10n.tr("正在更新订阅，请稍候…"),()->api.post("subscriptions/"+sub.optLong("id")+"/refresh",new JSONObject()),response->{showPage(2);if(response.has("refreshError")&&!response.isNull("refreshError"))textDialog(L10n.tr("订阅更新结果"),response.opt("refreshError").toString());else Toast.makeText(this,L10n.tr("订阅更新完成"),Toast.LENGTH_SHORT).show();}));
                Button[] toolsRow=paired(c,L10n.tr("编辑订阅"),()->subscriptionForm(sub),L10n.tr("删除订阅"),()->confirm(L10n.tr("删除订阅"),L10n.tr("将删除此订阅及其节点，请确认相关策略组仍有可用节点。"),()->task(L10n.tr("正在删除订阅…"),()->api.delete("subscriptions/"+sub.optLong("id")),response->showPage(2))));
                toolsRow[1].setTextColor(appearance.danger);
            }
        });
    }
    private void subscriptionForm(JSONObject existing) {
        subscriptionForm(existing, "", "");
    }
    private void subscriptionForm(JSONObject existing, String prefillName, String prefillLink) {
        LinearLayout fields=formFields();
        String initialName=existing==null?(prefillName==null?"":prefillName):existing.optString("tag");
        String initialLink=existing==null?(prefillLink==null?"":prefillLink):existing.optString("link");
        EditText name=field(fields,L10n.tr("订阅名称"),initialName,false,false);
        EditText link=field(fields,L10n.tr("订阅地址（包含凭据）"),initialLink,false,existing!=null||initialLink.isEmpty());
        Switch useProxy=new Switch(this);useProxy.setText(L10n.tr("通过当前代理更新"));useProxy.setTextColor(ink);useProxy.setChecked(existing!=null&&existing.optBoolean("useProxy"));fields.addView(useProxy);
        form(existing==null?L10n.tr("添加订阅"):L10n.tr("编辑订阅"),fields,()->task(L10n.tr("正在保存订阅…"),()->{
            String url=link.getText().toString().trim();java.net.URI uri=new java.net.URI(url);
            if(!("https".equals(uri.getScheme())||"http".equals(uri.getScheme()))||uri.getHost()==null)throw new Exception(L10n.tr("请填写有效的 HTTP 或 HTTPS 订阅地址"));
            JSONObject body=new JSONObject().put("tag",name.getText().toString()).put("link",url).put("useProxy",useProxy.isChecked());
            return existing==null?api.post("subscriptions",body):api.patch("subscriptions/"+existing.optLong("id"),body);
        },j->showPage(2)));
    }
    private String localTime(String value){
        try{return java.time.OffsetDateTime.parse(value).atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm",Locale.getDefault()));}
        catch(Exception error){return L10n.tr("暂未更新");}
    }
    private void inspector(String tool){startActivity(new Intent(this,InspectorActivity.class).putExtra("tool",tool));}
    private void loadWifi() {
        button(content,L10n.tr("分流与连接工具"),false,()->inspector("menu"));
        button(content,L10n.tr("网络诊断"),false,()->startActivity(new Intent(this,DiagnosticsActivity.class)));
        hint(card(L10n.tr("Wi-Fi 自动切换")),L10n.tr("黑名单中的 Wi-Fi 手机直连，名单外代理；白名单模式相反。移动数据策略独立。"));
        task(L10n.tr("正在读取网络策略…"),()->module.wifi(),info->{
            wifiConfig=new JSONObject(info.getJSONObject("config").toString());mode=wifiConfig.optString("mode","blacklist");
            LinearLayout c=card(L10n.tr("自动切换策略"));
            wifiEnabled=new Switch(this);wifiEnabled.setText(L10n.tr("启用 Wi-Fi 自动切换"));wifiEnabled.setTextColor(ink);wifiEnabled.setChecked(wifiConfig.optBoolean("enabled"));c.addView(wifiEnabled);actions.add(wifiEnabled);
            Spinner spinner=new Spinner(this);spinner.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{L10n.tr("黑名单 · 名单内直连"),L10n.tr("白名单 · 仅名单内代理")}));spinner.setSelection(mode.equals("blacklist")?0:1);c.addView(spinner);actions.add(spinner);
            wifiNames=field(c,L10n.tr("每行一个 Wi-Fi 名称，精确匹配、区分大小写"),join(wifiConfig.optJSONArray(mode)),true,false);wifiNames.setMinLines(5);actions.add(wifiNames);
            cellular=new Switch(this);cellular.setText(L10n.tr("非 Wi-Fi 网络使用代理"));cellular.setTextColor(ink);cellular.setChecked(wifiConfig.optBoolean("proxy_on_non_wifi",true));c.addView(cellular);actions.add(cellular);
            spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){String next=pos==0?"blacklist":"whitelist";if(next.equals(mode))return;try{wifiConfig.put(mode,parseNames(wifiNames.getText().toString()));mode=next;wifiNames.setText(join(wifiConfig.optJSONArray(mode)));wifiDraft=true;}catch(Exception e){error(e);}}});
            wifiNames.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int b,int c){}public void onTextChanged(CharSequence s,int a,int b,int c){wifiDraft=true;}public void afterTextChanged(android.text.Editable e){}});
            wifiEnabled.setOnCheckedChangeListener((b,on)->wifiDraft=true);cellular.setOnCheckedChangeListener((b,on)->wifiDraft=true);
            JSONObject current=info.optJSONObject("current");hint(c,L10n.tr("当前 Wi-Fi：")+(current==null||current.isNull("ssid")?L10n.tr("暂不可用"):current.optString("ssid")));
            button(c,L10n.tr("添加当前 Wi-Fi"),false,()->task(L10n.tr("正在读取当前 Wi-Fi…"),()->module.wifi(),fresh->{JSONObject network=fresh.optJSONObject("current");if(network==null||network.isNull("ssid"))throw new Exception(L10n.tr("当前没有可识别的 Wi-Fi"));String ssid=network.getString("ssid");JSONArray names=parseNames(wifiNames.getText().toString());boolean exists=false;for(int i=0;i<names.length();i++)exists|=ssid.equals(names.getString(i));if(!exists)names.put(ssid);wifiNames.setText(join(names));wifiDraft=true;}));
            button(c,L10n.tr("保存网络策略"),true,()->{
                try {
                    JSONObject save=new JSONObject(wifiConfig.toString()).put(mode,parseNames(wifiNames.getText().toString())).put("mode",mode).put("enabled",wifiEnabled.isChecked()).put("proxy_on_non_wifi",cellular.isChecked());
                    task(L10n.tr("正在保存网络策略…"),()->{module.saveWifi(save);return save;},saved->{wifiConfig=saved;wifiDraft=false;Toast.makeText(this,L10n.tr("已保存，策略将在数秒内生效"),Toast.LENGTH_LONG).show();});
                }catch(Exception e){error(e);}
            });
        });
    }
    static JSONArray parseNames(String text) throws Exception {
        LinkedHashSet<String> unique=new LinkedHashSet<>();
        for(String name:text.split("\\r?\\n",-1))if(!name.isEmpty()){
            if(name.getBytes(StandardCharsets.UTF_8).length>32)throw new Exception(L10n.tr("每个 Wi-Fi 名称最多 32 个 UTF-8 字节"));
            for(int i=0;i<name.length();i++)if(Character.isISOControl(name.charAt(i)))throw new Exception(L10n.tr("Wi-Fi 名称不能包含控制字符"));
            unique.add(name);
        }
        if(unique.size()>128)throw new Exception(L10n.tr("每份名单最多 128 项"));return new JSONArray(unique);
    }
    private String join(JSONArray values){if(values==null)return "";StringBuilder out=new StringBuilder();for(int i=0;i<values.length();i++){if(i>0)out.append('\n');out.append(values.optString(i));}return out.toString();}
    private void settings() {
        LinearLayout look=card(L10n.tr("外观"));
        hint(look,L10n.tr("云雾浅色与星夜深色，也可以随系统自动切换。"));
        button(look,L10n.labels(Appearance.LABELS)[Appearance.selected(this)],false,()->new AlertDialog.Builder(this)
            .setTitle(L10n.tr("选择外观")).setSingleChoiceItems(L10n.labels(Appearance.LABELS),Appearance.selected(this),(dialog,index)->{
                dialog.dismiss(); if(index!=Appearance.selected(this)){Appearance.save(this,index);recreate();}
            }).setNegativeButton(L10n.tr("取消"),null).show());
        LinearLayout language=card(L10n.tr("语言"));
        hint(language,L10n.tr("仅更改 App 界面语言，不修改节点、订阅或网络策略。"));
        button(language,L10n.options()[L10n.selected(this)],false,()->new AlertDialog.Builder(this)
            .setTitle(L10n.tr("选择语言")).setSingleChoiceItems(L10n.options(),L10n.selected(this),(dialog,index)->{
                dialog.dismiss();if(index!=L10n.selected(this)){L10n.save(this,index);recreate();}
            }).setNegativeButton(L10n.tr("取消"),null).show());
        LinearLayout service=card(L10n.tr("模块服务"));hint(service,L10n.tr("暂停代理会保留管理功能；停止服务会关闭整个代理后台。"));
        paired(service,L10n.tr("启动服务"),()->serviceCommand("start"),L10n.tr("重启服务"),()->confirm(L10n.tr("重启服务"),L10n.tr("代理连接会短暂中断，配置保留。"),()->serviceCommand("restart")));
        button(service,L10n.tr("停止服务"),false,()->confirm(L10n.tr("停止服务"),L10n.tr("管理接口与手机代理将停止，之后可从 App 再次启动。"),()->serviceCommand("stop"))).setTextColor(appearance.danger);
        LinearLayout options=card(L10n.tr("兼容与自启"));
        option(options,L10n.tr("开机启动"),status!=null&&status.optBoolean("autostart"),"autostart");
        option(options,L10n.tr("Google 服务联网兼容"),status!=null&&status.optBoolean("googleNetworkCompat"),"google-network");
        hint(options,L10n.tr("Google 兼容只适用于已验证的 ColorOS 框架，保留原有选项。"));
        LinearLayout tools=card(L10n.tr("维护工具"));
        button(tools,L10n.tr("网络工具与功能能力"),false,()->inspector("capabilities"));
        button(tools,L10n.tr("网络诊断"),false,()->startActivity(new Intent(this,DiagnosticsActivity.class)));
        button(tools,L10n.tr("应用当前配置"),false,()->task(L10n.tr("正在应用配置…"),()->api.post("runtime/reload",new JSONObject()),j->{Toast.makeText(this,L10n.tr("配置已应用"),Toast.LENGTH_SHORT).show();refreshStatus(false);}));
        button(tools,L10n.tr("备份配置与名单"),false,()->task(L10n.tr("正在一致性备份，服务会短暂重启…"),()->module.command("backup"),value->{
            String path="";for(String line:value.split("\\r?\\n"))if(line.startsWith("/data/adb/daenext/backups/")&&line.endsWith(".tar.gz"))path=line;
            textDialog(L10n.tr("备份完成"),path.isEmpty()?L10n.tr("备份操作完成，请在模块备份目录核对文件。"):L10n.tr("备份已保存在：\n")+path);
        }));
        button(tools,L10n.tr("查看运行日志"),false,()->task(L10n.tr("正在读取日志…"),()->module.command("logs"),value->textDialog(L10n.tr("运行日志 · 仅在本机显示"),value)));
        button(tools,L10n.tr("高级管理面板"),false,()->panel("/"));
        hint(card("DaedNext Manager · 0.1.19"),L10n.tr("需要 Root 授权和 alpha7+ 模块。界面视觉参考 Opal，管理交互参考 NetProxy；保留你的账户与配置，不上传设备数据。"));
    }
    // Native configuration workspace. Saving never implicitly reloads the runtime.
    private void loadConfigs() {
        resourceHeading(0,L10n.tr("一份配置，掌握连接的基础行为。"));
        button(content,L10n.tr("配置校验与历史"),false,()->inspector("config"));
        LinearLayout top=card(L10n.tr("运行参数"));hint(top,L10n.tr("编辑核心参数和连通性探测。保存后，点击“应用当前配置”使修改生效。"));
        paired(top,L10n.tr("新建配置"),()->task(L10n.tr("正在准备配置…"),()->api.get("configs"),data->{
            JSONArray list=items(data);JSONObject template=null;
            for(int i=0;i<list.length();i++)if(list.getJSONObject(i).optBoolean("selected"))template=list.getJSONObject(i);
            if(template==null&&list.length()>0)template=list.getJSONObject(0);
            if(template==null)task(L10n.tr("正在读取默认值…"),()->api.post("configs/parsed",new JSONObject()),j->configForm(null,j.optJSONObject("parsedGlobal")));
            else configForm(null,template.optJSONObject("parsedGlobal"));
        }),L10n.tr("刷新"),()->showPage(5));
        button(top,L10n.tr("应用当前配置"),true,()->confirm(L10n.tr("应用当前配置"),L10n.tr("将应用已选配置与群组设置，代理连接可能短暂重建。"),()->task(L10n.tr("正在应用配置…"),()->api.post("runtime/reload",new JSONObject()),j->{Toast.makeText(this,L10n.tr("配置已应用"),Toast.LENGTH_SHORT).show();refreshStatus(false);})));
        task(L10n.tr("正在读取配置…"),()->api.get("configs"),result->{
            JSONArray list=items(result);
            if(list.length()==0)hint(card(L10n.tr("还没有配置")),L10n.tr("新建一份配置后，选择并应用。"));
            for(int i=0;i<list.length();i++){
                JSONObject config=list.getJSONObject(i),values=config.optJSONObject("parsedGlobal");
                LinearLayout c=card(config.optString("name",L10n.tr("未命名配置")));
                TextView state=text(config.optBoolean("selected")?L10n.tr("● 已选配置"):L10n.tr("备用配置"),12,config.optBoolean("selected")?accent:muted);c.addView(state);
                if(values!=null){
                    hint(c,L10n.tr("检查间隔  ")+values.optString("checkInterval","—")+L10n.tr("    拨号模式  ")+values.optString("dialMode","—"));
                    hint(c,L10n.tr("日志级别  ")+values.optString("logLevel","—"));
                }else hint(c,L10n.tr("解析异常：")+config.optString("parseError",L10n.tr("无法读取结构化参数")));
                paired(c,L10n.tr("编辑参数"),()->task(L10n.tr("正在读取参数…"),()->api.get("configs/"+config.optLong("id")),fresh->configForm(fresh,fresh.optJSONObject("parsedGlobal"))),
                    L10n.tr("更多"),()->new AlertDialog.Builder(this).setTitle(config.optString("name"))
                        .setItems(new String[]{L10n.tr("选择此配置"),L10n.tr("复制配置"),L10n.tr("删除配置")},(dialog,index)->{
                            if(index==0)task(L10n.tr("正在选择配置…"),()->api.post("configs/"+config.optLong("id")+"/select",new JSONObject()),j->{showPage(5);Toast.makeText(this,L10n.tr("已选择，应用后生效"),Toast.LENGTH_LONG).show();});
                            else if(index==1){try{configForm(null,values);}catch(Exception e){error(e);}}
                            else if(config.optBoolean("selected"))error(new Exception(L10n.tr("当前配置已被选中，请先选择另一份配置后再删除")));
                            else confirm(L10n.tr("删除配置"),L10n.tr("将删除“")+config.optString("name")+L10n.tr("”。正在运行使用的配置无法删除。"),()->task(L10n.tr("正在删除配置…"),()->api.delete("configs/"+config.optLong("id")),j->showPage(5)));
                        }).show());
            }
        });
    }
    private Spinner choices(LinearLayout parent,String label,String value,String[] values){
        hint(parent,label);ArrayList<String> options=new ArrayList<>(Arrays.asList(values));
        if(!options.contains(value))options.add(value);
        Spinner spinner=new Spinner(this);spinner.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,options));
        spinner.setSelection(options.indexOf(value));parent.addView(spinner,new LinearLayout.LayoutParams(-1,dp(48)));return spinner;
    }
    private void formHeading(LinearLayout parent,String title){TextView heading=text(title,17,accent);heading.setPadding(0,dp(16),0,dp(8));parent.addView(heading);}
    private void configForm(JSONObject existing,JSONObject source) throws Exception {
        if(source==null)throw new Exception(L10n.tr("配置解析失败，请先检查原配置；未修改任何参数"));
        JSONObject original=new JSONObject(source.toString());LinearLayout fields=formFields();
        EditText name=field(fields,L10n.tr("配置名称"),existing==null?L10n.tr("新配置"):existing.optString("name"),false,false);
        Map<String,EditText> inputs=new LinkedHashMap<>();Map<String,Switch> toggles=new LinkedHashMap<>();
        Map<String,Spinner> selects=new LinkedHashMap<>();
        String[][] definitions={
            {L10n.tr("连接与探测"),"checkInterval",L10n.tr("检查间隔（如 50s）"),"checkTolerance",L10n.tr("切换容差（如 50ms）"),"tcpCheckUrl",L10n.tr("TCP 探测地址 · 每行一项"),"udpCheckDns",L10n.tr("UDP DNS 探测地址 · 每行一项"),"tcpCheckHttpMethod",L10n.tr("HTTP 探测方法"),"sniffingTimeout",L10n.tr("流量嗅探超时")},
            {L10n.tr("拨号与日志"),"dialMode",L10n.tr("拨号模式"),"logLevel",L10n.tr("日志级别"),"fallbackResolver",L10n.tr("备用 DNS 地址"),"tlsImplementation",L10n.tr("TLS 实现"),"utlsImitate",L10n.tr("uTLS 客户端指纹"),"bandwidthMaxTx",L10n.tr("最大上传带宽"),"bandwidthMaxRx",L10n.tr("最大下载带宽")},
            {L10n.tr("接口与兼容"),"wanInterface",L10n.tr("WAN 接口 · 每行一项"),"lanInterface",L10n.tr("LAN 接口 · 每行一项"),"allowInsecure",L10n.tr("允许不安全 TLS"),"tproxyPortProtect",L10n.tr("保护透明代理端口"),"disableWaitingNetwork",L10n.tr("不等待网络就绪"),"enableLocalTcpFastRedirect",L10n.tr("本机 TCP 快速重定向"),"autoConfigKernelParameter",L10n.tr("自动设置内核参数"),"mptcp",L10n.tr("启用 MPTCP")}
        };
        for(String[] section:definitions){formHeading(fields,section[0]);for(int i=1;i<section.length;i+=2){
            String key=section[i],label=section[i+1];if(!original.has(key))continue;Object value=original.get(key);
            if(value instanceof Boolean){Switch toggle=new Switch(this);toggle.setText(label);toggle.setTextColor(ink);toggle.setChecked((Boolean)value);toggle.setPadding(0,dp(10),0,dp(10));fields.addView(toggle);toggles.put(key,toggle);}
            else if(key.equals("dialMode"))selects.put(key,choices(fields,label,value.toString(),new String[]{"domain+","domain","ip","domain++"}));
            else if(key.equals("logLevel"))selects.put(key,choices(fields,label,value.toString(),new String[]{"trace","debug","info","warn","error","fatal"}));
            else if(key.equals("tcpCheckHttpMethod"))selects.put(key,choices(fields,label,value.toString(),new String[]{"HEAD","GET"}));
            else inputs.put(key,field(fields,label,value instanceof JSONArray?join((JSONArray)value):value.toString(),value instanceof JSONArray,false));
        }}
        hint(fields,L10n.tr("透明代理端口、路由标记及其他参数沿用原值。保存不会自动切换当前连接。"));
        form(existing==null?L10n.tr("新建配置"):L10n.tr("编辑配置"),fields,()->{
            try{
                String title=name.getText().toString().trim();if(title.isEmpty())throw new Exception(L10n.tr("请填写配置名称"));
                JSONObject edited=new JSONObject(original.toString());
                for(Map.Entry<String,EditText> entry:inputs.entrySet()){
                    String key=entry.getKey(),value=entry.getValue().getText().toString().trim();
                    if(original.get(key) instanceof JSONArray){JSONArray array=new JSONArray();for(String line:value.split("\\r?\\n"))if(!line.trim().isEmpty())array.put(line.trim());edited.put(key,array);}
                    else edited.put(key,value);
                }
                for(Map.Entry<String,Switch> entry:toggles.entrySet())edited.put(entry.getKey(),entry.getValue().isChecked());
                for(Map.Entry<String,Spinner> entry:selects.entrySet())edited.put(entry.getKey(),entry.getValue().getSelectedItem().toString());
                JSONObject body=new JSONObject().put("name",title).put("parsedGlobal",edited);
                task(L10n.tr("正在校验并保存配置…"),()->{
                    if(existing==null)return api.post("configs",body);
                    JSONObject latest=api.get("configs/"+existing.getLong("id"));
                    if(latest.optLong("version")!=existing.optLong("version"))throw new Exception(L10n.tr("配置已被其他页面修改，请取消后刷新再编辑"));
                    return api.patch("configs/"+existing.getLong("id"),body);
                },j->{showPage(5);Toast.makeText(this,L10n.tr("已保存，应用后生效"),Toast.LENGTH_LONG).show();});
            }catch(Exception e){error(e);}
        });
    }

    // Native group workspace and per-membership changes preserve unrelated filters.
    private static final String[] POLICIES={"min_moving_avg","min_avg10","min","random","fixed"};
    private static final String[] POLICY_LABELS={"平滑延迟优选","最近十次平均优选","最低延迟","随机选择","固定单节点"};
    private String policyLabel(String key){for(int i=0;i<POLICIES.length;i++)if(POLICIES[i].equals(key))return L10n.tr(POLICY_LABELS[i]);return key;}
    private void loadGroups(){
        resourceHeading(3,L10n.tr("把候选节点组织成适合你的出口。"));
        LinearLayout top=card(L10n.tr("代理出口"));hint(top,L10n.tr("导入节点后，请在管理成员中添加节点或关联订阅，并在路由中引用此群组。编辑后在配置页应用，使修改生效。"));
        paired(top,L10n.tr("新建群组"),()->groupForm(null),L10n.tr("刷新"),()->showPage(6));
        task(L10n.tr("正在读取群组…"),()->api.get("groups?summary=true"),result->{
            JSONArray groups=items(result);if(groups.length()==0)hint(card(L10n.tr("还没有群组")),L10n.tr("新建群组，再添加节点或订阅。"));
            for(int i=0;i<groups.length();i++){
                JSONObject group=groups.getJSONObject(i);LinearLayout c=card(group.optString("name",L10n.tr("未命名群组")));
                c.addView(text(policyLabel(group.optString("policy")),14,accent));
                hint(c,group.optInt("nodeCount")+L10n.tr(" 个直接节点  ·  ")+group.optInt("subscriptionCount")+L10n.tr(" 个订阅  ·  ")+group.optInt("materializedCandidateCount")+L10n.tr(" 个候选"));
                JSONObject selected=group.optJSONObject("runtimeSelectedNode"),best=group.optJSONObject("bestNode");
                if(selected!=null)hint(c,L10n.tr("运行时出口  ")+selected.optString("name","—"));
                else if(best!=null)hint(c,L10n.tr("最近探测优选  ")+best.optString("name","—"));
                paired(c,L10n.tr("管理成员"),()->groupDetails(group.optLong("id")),L10n.tr("编辑策略"),()->task(L10n.tr("正在读取策略…"),()->api.get("groups/"+group.optLong("id")),this::groupForm));
            }
        });
    }
    private void groupForm(JSONObject group){
        LinearLayout fields=formFields();EditText name=field(fields,L10n.tr("群组名称"),group==null?"":group.optString("name"),false,false);
        hint(fields,L10n.tr("出口选择策略"));Spinner policy=new Spinner(this);policy.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,L10n.labels(POLICY_LABELS)));
        int selected=0;for(int i=0;group!=null&&i<POLICIES.length;i++)if(POLICIES[i].equals(group.optString("policy")))selected=i;
        policy.setSelection(selected);fields.addView(policy,new LinearLayout.LayoutParams(-1,dp(48)));
        hint(fields,L10n.tr("固定策略只允许一个候选节点；自动优选依据探测结果选择出口。"));
        if(group!=null)hint(fields,L10n.tr("修改名称后，引用此群组的路由规则也需要同步。"));
        JSONArray params=group==null?new JSONArray():group.optJSONArray("policyParams");StringBuilder existing=new StringBuilder();
        if(params!=null)for(int i=0;i<params.length();i++){JSONObject param=params.optJSONObject(i);if(param!=null){if(existing.length()>0)existing.append('\n');existing.append(param.optString("key")).append('=').append(param.optString("val"));}}
        EditText options=field(fields,L10n.tr("可选策略参数 · 每行 key=value"),existing.toString(),true,false);
        form(group==null?L10n.tr("新建群组"):L10n.tr("编辑群组"),fields,()->{
            try{
                String title=name.getText().toString().trim();if(!title.matches("[\\p{L}_][\\p{L}\\p{N}_-]*"))throw new Exception(L10n.tr("名称可使用中英文字、数字、下划线或连字符，以文字或下划线开头"));
                JSONArray values=new JSONArray();HashSet<String> keys=new HashSet<>();
                for(String line:options.getText().toString().split("\\r?\\n"))if(!line.trim().isEmpty()){
                    int split=line.indexOf('=');if(split<1)throw new Exception(L10n.tr("策略参数请按 key=value 填写"));
                    String key=line.substring(0,split).trim();if(!keys.add(key))throw new Exception(L10n.tr("策略参数不能重复：")+key);
                    values.put(new JSONObject().put("key",key).put("val",line.substring(split+1).trim()));
                }
                JSONObject body=new JSONObject().put("name",title).put("policy",POLICIES[policy.getSelectedItemPosition()]).put("policyParams",values);
                task(L10n.tr("正在保存群组…"),()->{
                    if(group==null)return api.post("groups",body);
                    JSONObject latest=api.get("groups/"+group.getLong("id"));
                    if(latest.optLong("version")!=group.optLong("version"))throw new Exception(L10n.tr("群组已被修改，请取消后刷新再编辑"));
                    return api.patch("groups/"+group.getLong("id"),body);
                },j->{showPage(6);Toast.makeText(this,L10n.tr("已保存，应用后生效"),Toast.LENGTH_LONG).show();});
            }catch(Exception e){error(e);}
        });
    }
    private void groupDetails(long id){
        task(L10n.tr("正在读取群组成员…"),()->api.get("groups/"+id),group->{
            content.removeAllViews();actions.clear();generation++;detailGroupId=id;pageTitle.setText(group.optString("name",L10n.tr("群组")));
            LinearLayout top=card(L10n.tr("群组策略"));top.addView(text(policyLabel(group.optString("policy")),17,accent));
            hint(top,L10n.tr("成员变更保存到群组，应用配置后更新代理出口。"));paired(top,L10n.tr("编辑策略"),()->groupForm(group),L10n.tr("返回群组"),()->showPage(6));
            LinearLayout nodes=card(L10n.tr("直接节点"));JSONArray nodeList=group.optJSONArray("nodes");
            hint(nodes,(nodeList==null?0:nodeList.length())+L10n.tr(" 个节点，独立于订阅筛选"));button(nodes,L10n.tr("添加节点"),false,()->pickGroupNodes(group));
            if(nodeList!=null)for(int i=0;i<nodeList.length();i++){
                JSONObject node=nodeList.getJSONObject(i);LinearLayout c=card(node.optString("name",L10n.tr("未命名节点")));hint(c,node.optString("protocol").toUpperCase(Locale.ROOT));
                button(c,L10n.tr("移出群组"),false,()->confirm(L10n.tr("移出节点"),L10n.tr("只移出当前群组，保留节点本身。"),()->task(L10n.tr("正在移出节点…"),()->api.delete("groups/"+id+"/nodes",new JSONObject().put("nodeIds",new JSONArray().put(node.getLong("id")))),j->groupDetails(id)))).setTextColor(appearance.danger);
            }
            LinearLayout subs=card(L10n.tr("订阅成员"));JSONArray subscriptions=group.optJSONArray("subscriptions");
            hint(subs,(subscriptions==null?0:subscriptions.length())+L10n.tr(" 个订阅，每份订阅可单独筛选节点"));button(subs,L10n.tr("添加订阅"),false,()->pickGroupSubscription(id));
            if(subscriptions!=null)for(int i=0;i<subscriptions.length();i++){
                JSONObject subscription=subscriptions.getJSONObject(i);LinearLayout c=card(subscription.optString("tag",L10n.tr("未命名订阅")));
                String filter=subscription.isNull("nameFilterRegex")?"":subscription.optString("nameFilterRegex");hint(c,L10n.tr("筛选  ")+(filter.isEmpty()?L10n.tr("全部节点"):filter));hint(c,L10n.tr("匹配 ")+subscription.optInt("matchedCount")+L10n.tr(" 个节点"));
                paired(c,L10n.tr("筛选与节点"),()->subscriptionMembership(id,subscription),L10n.tr("移出订阅"),()->confirm(L10n.tr("移出订阅"),L10n.tr("只解除与当前群组的关联，保留订阅和节点。"),()->task(L10n.tr("正在移出订阅…"),()->api.delete("groups/"+id+"/subscriptions",new JSONObject().put("subscriptionIds",new JSONArray().put(subscription.getLong("subscriptionId")))),j->groupDetails(id))))[1].setTextColor(appearance.danger);
            }
            button(content,L10n.tr("删除群组"),false,()->confirm(L10n.tr("删除群组"),L10n.tr("将删除群组及其成员关联，节点和订阅仍保留。正在运行使用的群组无法删除。"),()->task(L10n.tr("正在删除群组…"),()->api.delete("groups/"+id),j->showPage(6)))).setTextColor(appearance.danger);
            scroll.post(()->scroll.scrollTo(0,0));
        });
    }
    private void pickGroupNodes(JSONObject group){
        task(L10n.tr("正在读取可用节点…"),()->{
            JSONArray all=items(api.get("nodes")),subscribed=items(api.get("nodes?independent=false"));for(int i=0;i<subscribed.length();i++)all.put(subscribed.get(i));return all;
        },all->{
            HashSet<Long> attached=new HashSet<>();JSONArray current=group.optJSONArray("nodes");if(current!=null)for(int i=0;i<current.length();i++)attached.add(current.getJSONObject(i).getLong("id"));
            ArrayList<JSONObject> available=new ArrayList<>();for(int i=0;i<all.length();i++)if(!attached.contains(all.getJSONObject(i).getLong("id")))available.add(all.getJSONObject(i));
            if(available.isEmpty()){Toast.makeText(this,L10n.tr("没有可添加的节点"),Toast.LENGTH_SHORT).show();return;}
            String[] labels=new String[available.size()];boolean[] checked=new boolean[labels.length];for(int i=0;i<labels.length;i++)labels[i]=available.get(i).optString("name",L10n.tr("未命名节点"));
            AlertDialog picker=new AlertDialog.Builder(this).setTitle(L10n.tr("添加节点")).setMultiChoiceItems(labels,checked,(d,index,on)->checked[index]=on).setNegativeButton(L10n.tr("取消"),null).setPositiveButton(L10n.tr("添加"),null).create();
            picker.setOnShowListener(d->picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                if(busy)return;JSONArray ids=new JSONArray();for(int i=0;i<checked.length;i++)if(checked[i])ids.put(available.get(i).optLong("id"));
                if(ids.length()==0){Toast.makeText(this,L10n.tr("请至少选择一个节点"),Toast.LENGTH_SHORT).show();return;}
                task(L10n.tr("正在添加节点…"),()->api.post("groups/"+group.getLong("id")+"/nodes",new JSONObject().put("nodeIds",ids)),j->{picker.dismiss();groupDetails(group.getLong("id"));});
            }));picker.show();
        });
    }
    private void pickGroupSubscription(long groupId){
        task(L10n.tr("正在读取订阅…"),()->api.get("subscriptions"),result->{
            JSONArray list=items(result);if(list.length()==0){Toast.makeText(this,L10n.tr("请先在订阅页添加订阅"),Toast.LENGTH_SHORT).show();return;}
            String[] labels=new String[list.length()];for(int i=0;i<labels.length;i++)labels[i]=list.getJSONObject(i).optString("tag",L10n.tr("未命名订阅"));
            new AlertDialog.Builder(this).setTitle(L10n.tr("选择订阅")).setItems(labels,(d,index)->{
                try{
                    long id=list.getJSONObject(index).getLong("id");
                    task(L10n.tr("正在读取订阅关联…"),()->api.get("groups/"+groupId),group->{
                        JSONArray attached=group.optJSONArray("subscriptions");
                        if(attached!=null)for(int i=0;i<attached.length();i++){JSONObject sub=attached.getJSONObject(i);if(sub.optLong("subscriptionId")==id){subscriptionMembership(groupId,sub);return;}}
                        subscriptionMembership(groupId,new JSONObject().put("subscriptionId",id).put("tag",labels[index]));
                    });
                }catch(Exception e){error(e);}
            }).setNegativeButton(L10n.tr("取消"),null).show();
        });
    }
    private void subscriptionMembership(long groupId,JSONObject subscription){
        LinearLayout fields=formFields();hint(fields,subscription.optString("tag",L10n.tr("订阅")));
        EditText filter=field(fields,L10n.tr("节点名称筛选 · 正则表达式，留空表示全部"),subscription.isNull("nameFilterRegex")?"":subscription.optString("nameFilterRegex"),false,false);
        JSONArray matched=subscription.optJSONArray("matchedNodes");if(matched!=null){formHeading(fields,L10n.tr("当前匹配节点"));for(int i=0;i<matched.length();i++)hint(fields,matched.optJSONObject(i).optString("name",L10n.tr("未命名节点")));}
        form(L10n.tr("订阅筛选"),fields,()->{
            try{String expression=filter.getText().toString();JSONObject body=new JSONObject().put("subscriptionIds",new JSONArray().put(subscription.getLong("subscriptionId"))).put("nameFilterRegex",expression.isEmpty()?JSONObject.NULL:expression);
                task(L10n.tr("正在保存订阅筛选…"),()->api.post("groups/"+groupId+"/subscriptions",body),j->groupDetails(groupId));
            }catch(Exception e){error(e);}
        });
    }
    // DNS and routing share the resource shell, with native per-item editors.
    private int sectionPage(String kind){return kind.equals("dns")?7:8;}
    private String sectionKey(String kind){return kind.equals("dns")?"dns":"routing";}
    private void loadSections(String kind){
        boolean dns=kind.equals("dns");int target=sectionPage(kind);resourceHeading(dns?1:2,dns?L10n.tr("为每一次查询，安排合适的解析路径。"):L10n.tr("从第一条规则到最终出口，清晰掌握流量去向。"));
        LinearLayout controls=card(dns?L10n.tr("解析方案"):L10n.tr("路由方案"));hint(controls,L10n.tr("选择与编辑分开保存，应用配置后才更新当前连接。"));
        paired(controls,dns?L10n.tr("新建 DNS"):L10n.tr("新建路由"),()->task(L10n.tr("正在准备方案…"),()->api.get(kind),result->{
            JSONArray list=items(result);JSONObject template=null;for(int i=0;i<list.length();i++)if(list.getJSONObject(i).optBoolean("selected"))template=list.getJSONObject(i);
            if(template==null&&list.length()>0)template=list.getJSONObject(0);sectionNameForm(kind,template,true);
        }),L10n.tr("刷新"),()->showPage(target));
        task(L10n.tr("正在读取方案…"),()->api.get(kind),result->{
            JSONArray list=items(result);if(list.length()==0)hint(card(L10n.tr("还没有方案")),L10n.tr("新建一份方案，再添加上游或规则。"));
            for(int i=0;i<list.length();i++){
                JSONObject section=list.getJSONObject(i);LinearLayout c=card(section.optString("name",L10n.tr("未命名方案")));
                c.addView(text(section.optBoolean("selected")?L10n.tr("● 已选方案"):L10n.tr("备用方案"),12,section.optBoolean("selected")?accent:muted));
                String raw=section.optString(sectionKey(kind));
                try{if(dns){String wrapped=ResourceText.wrap("dns",raw);ResourceText.Block area=ResourceText.path(wrapped,"dns","upstream");hint(c,(area==null?0:ResourceText.entries(wrapped,area.open+1,area.close).size())+L10n.tr(" 个上游  ·  ")+ResourceText.rules(wrapped,true,"request").size()+L10n.tr(" 项查询规则"));}
                    else hint(c,ResourceText.rules(raw,false,"").size()+L10n.tr(" 项规则  ·  自上而下匹配"));
                }catch(Exception e){hint(c,L10n.tr("自定义方案 · 可在完整文本中检查"));}
                paired(c,dns?L10n.tr("管理解析"):L10n.tr("管理规则"),()->sectionDetails(kind,section.optLong("id")),L10n.tr("更多"),()->sectionMenu(kind,section));
            }
        });
    }
    private void sectionMenu(String kind,JSONObject section){
        new AlertDialog.Builder(this).setTitle(section.optString("name")).setItems(new String[]{L10n.tr("选择此方案"),L10n.tr("复制方案"),L10n.tr("重命名"),L10n.tr("删除方案")},(d,index)->{
            if(index==0)task(L10n.tr("正在选择方案…"),()->api.post(kind+"/"+section.optLong("id")+"/select",new JSONObject()),j->{showPage(sectionPage(kind));Toast.makeText(this,L10n.tr("已选择，应用配置后生效"),Toast.LENGTH_LONG).show();});
            else if(index==1)sectionNameForm(kind,section,true);
            else if(index==2)sectionNameForm(kind,section,false);
            else if(section.optBoolean("selected"))error(new Exception(L10n.tr("请先选择其他方案，再删除当前方案")));
            else confirm(L10n.tr("删除方案"),L10n.tr("将删除“")+section.optString("name")+"”。",()->task(L10n.tr("正在删除方案…"),()->api.delete(kind+"/"+section.optLong("id")),j->showPage(sectionPage(kind))));
        }).show();
    }
    private void sectionNameForm(String kind,JSONObject template,boolean copy){
        LinearLayout fields=formFields();EditText name=field(fields,L10n.tr("方案名称"),copy?L10n.tr("新")+(kind.equals("dns")?"DNS":L10n.tr("路由"))+L10n.tr("方案"):template.optString("name"),false,false);
        if(copy)hint(fields,template==null?L10n.tr("创建后可添加上游与规则。"):L10n.tr("以“")+template.optString("name")+L10n.tr("”为模板，原方案保持不变。"));
        form(copy?L10n.tr("新建方案"):L10n.tr("重命名"),fields,()->{
            String title=name.getText().toString().trim();if(title.isEmpty()){error(new Exception(L10n.tr("请填写方案名称")));return;}
            task(L10n.tr("正在保存方案…"),()->{
                JSONObject body=new JSONObject().put("name",title);
                if(copy){String raw=template==null?(kind.equals("dns")?"dns {\n upstream { resolver: 'udp://223.5.5.5:53' }\n routing { request { fallback: resolver } }\n}\n":"fallback: direct\n"):template.getString(sectionKey(kind));validateSection(kind,raw);body.put(sectionKey(kind),raw);return api.post(kind,body);}
                ensureSectionVersion(kind,template);return api.patch(kind+"/"+template.getLong("id"),body);
            },j->{if(copy)sectionDetails(kind,j.getLong("id"));else showPage(sectionPage(kind));});
        });
    }
    private void ensureSectionVersion(String kind,JSONObject section)throws Exception{
        JSONObject latest=api.get(kind+"/"+section.getLong("id"));if(latest.optLong("version")!=section.optLong("version"))throw new Exception(L10n.tr("方案已被其他页面修改，请取消并刷新后重试"));
    }
    private void validateSection(String kind,String raw)throws Exception{
        String full=api.get("user/me/dae-config-file").getString("content"),key=sectionKey(kind);
        ResourceText.Block block=ResourceText.block(full,key,0,full.length());String wrapped=ResourceText.wrap(key,raw);
        String candidate=block==null?full+"\n"+wrapped:full.substring(0,block.start)+wrapped+full.substring(block.close+1);
        api.post("user/me/dae-config-file/preview",new JSONObject().put("content",candidate));
    }
    private void saveSection(String kind,JSONObject section,String raw){
        task(L10n.tr("正在校验并保存…"),()->{validateSection(kind,raw);ensureSectionVersion(kind,section);return api.patch(kind+"/"+section.getLong("id"),new JSONObject().put(sectionKey(kind),raw).put("expectedVersion",section.optLong("version")));},j->{sectionDetails(kind,section.optLong("id"));Toast.makeText(this,L10n.tr("已保存，应用配置后生效"),Toast.LENGTH_LONG).show();});
    }
    private void sectionDetails(String kind,long id){
        task(L10n.tr("正在读取方案…"),()->new JSONObject().put("section",api.get(kind+"/"+id)).put("groups",api.get("groups?summary=true")),result->{
            JSONObject section=result.getJSONObject("section");resourceGroups=items(result.getJSONObject("groups"));
            content.removeAllViews();actions.clear();generation++;detailSection=section;detailKind=kind;pageTitle.setText(section.optString("name"));
            LinearLayout top=card(kind.equals("dns")?L10n.tr("DNS 解析"):L10n.tr("流量路由"));hint(top,section.optBoolean("selected")?L10n.tr("当前已选方案 · 修改后需应用配置"):L10n.tr("备用方案 · 可先编辑再选择"));
            button(top,kind.equals("dns")?L10n.tr("DNS 排查"):L10n.tr("分流查询器"),false,()->inspector(kind.equals("dns")?"dns":"trace"));
            button(top,L10n.tr("配置校验与历史"),false,()->inspector("config"));
            paired(top,L10n.tr("返回列表"),()->showPage(sectionPage(kind)),L10n.tr("完整文本"),()->sectionSourceForm(kind,section));
            try{if(kind.equals("dns"))dnsCards(section);else ruleCards(kind,section,"");}
            catch(Exception e){hint(card(L10n.tr("保留自定义内容")),L10n.tr("此方案包含复杂结构，可使用完整文本编辑；原文已保留。"));}
            scroll.post(()->scroll.scrollTo(0,0));
        });
    }
    private void sectionSourceForm(String kind,JSONObject section){
        LinearLayout fields=formFields();hint(fields,L10n.tr("高级语法可在这里编辑，保存前会检查完整配置。"));EditText source=field(fields,L10n.tr("完整方案"),section.optString(sectionKey(kind)),true,false);source.setTypeface(Typeface.MONOSPACE);
        form(L10n.tr("完整文本"),fields,()->saveSection(kind,section,source.getText().toString()));
    }
    private String[] upstream(ResourceText.Entry entry){
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?s)^([\\p{L}_][\\p{L}\\p{N}_-]*)\\s*:\\s*(['\"])(.*)\\2$").matcher(entry.text);
        return m.matches()?new String[]{m.group(1),m.group(3).replace("\\'","'").replace("\\\\","\\")}:null;
    }
    private List<String> dnsAliases(String raw){
        ArrayList<String> aliases=new ArrayList<>();ResourceText.Block b=ResourceText.path(raw,"dns","upstream");
        if(b!=null)for(ResourceText.Entry entry:ResourceText.entries(raw,b.open+1,b.close)){String[] value=upstream(entry);if(value!=null)aliases.add(value[0]);}return aliases;
    }
    private String endpointLabel(String value){
        try{java.net.URI uri=new java.net.URI(value);if(uri.getRawQuery()!=null||uri.getRawUserInfo()!=null)return uri.getScheme()+"://"+(uri.getHost()==null?L10n.tr("上游地址"):uri.getHost())+(uri.getPort()<0?"":":"+uri.getPort())+(uri.getPath()==null?"":uri.getPath());}catch(Exception ignored){}return value;
    }
    private void dnsCards(JSONObject section){
        String raw=ResourceText.wrap("dns",section.optString("dns"));LinearLayout heading=card(L10n.tr("解析上游"));hint(heading,L10n.tr("每个上游拥有独立名称，供查询规则选择。"));button(heading,L10n.tr("添加上游"),false,()->upstreamForm(section,null));
        ResourceText.Block block=ResourceText.path(raw,"dns","upstream");
        if(block!=null)for(ResourceText.Entry entry:ResourceText.entries(raw,block.open+1,block.close)){
            String[] values=upstream(entry);if(values==null){hint(card(L10n.tr("自定义上游")),entry.text);continue;}
            LinearLayout c=card(values[0]);hint(c,endpointLabel(values[1]));
            paired(c,L10n.tr("编辑地址"),()->upstreamForm(section,entry),L10n.tr("移除"),()->{
                for(String phase:new String[]{"request","response"})for(ResourceText.Entry rule:ResourceText.rules(raw,true,phase)){
                    String destination=rule.fallback()?rule.text.substring(rule.text.indexOf(':')+1).trim():rule.arrow()<0?"":rule.text.substring(rule.arrow()+2).trim();
                    if(destination.equals(values[0])||destination.startsWith(values[0]+"(")){error(new Exception(L10n.tr("此上游仍被规则引用，请先修改对应规则")));return;}
                }
                confirm(L10n.tr("移除上游"),L10n.tr("将移除“")+values[0]+"”。",()->saveSection("dns",section,ResourceText.remove(raw,entry)));
            })[1].setTextColor(appearance.danger);
        }
        ruleCards("dns",section,"request");ruleCards("dns",section,"response");
    }
    private void upstreamForm(JSONObject section,ResourceText.Entry existing){
        String raw=ResourceText.wrap("dns",section.optString("dns"));String[] original=existing==null?null:upstream(existing);
        LinearLayout fields=formFields();EditText alias=field(fields,L10n.tr("上游名称"),original==null?"":original[0],false,false);if(existing!=null)alias.setEnabled(false);
        EditText address=field(fields,L10n.tr("上游地址"),original==null?"":original[1],false,false);hint(fields,L10n.tr("例如 udp://223.5.5.5:53 或 https://dns.google/dns-query。已有名称保持固定，避免影响引用。"));
        form(existing==null?L10n.tr("添加上游"):L10n.tr("编辑上游"),fields,()->{
            try{String name=alias.getText().toString().trim(),url=address.getText().toString().trim();if(!name.matches("[A-Za-z_][A-Za-z0-9_-]*"))throw new Exception(L10n.tr("名称请使用字母、数字、下划线或连字符"));if(url.isEmpty()||url.indexOf('\n')>=0)throw new Exception(L10n.tr("请填写单行上游地址"));
                String line=name+": "+ResourceText.quoted(url),edited;
                if(existing!=null)edited=ResourceText.replace(raw,existing,line);
                else{if(dnsAliases(raw).contains(name))throw new Exception(L10n.tr("上游名称已存在"));String prepared=ResourceText.ensureDnsPath(raw,"upstream");ResourceText.Block b=ResourceText.path(prepared,"dns","upstream");edited=prepared.substring(0,b.close)+"\n  "+line+"\n"+prepared.substring(b.close);}
                saveSection("dns",section,edited);
            }catch(Exception e){error(e);}
        });
    }
    private String[] ruleDestinations(String kind,String phase,String raw){
        LinkedHashSet<String> values=new LinkedHashSet<>();if(kind.equals("dns")){values.addAll(dnsAliases(raw));if(phase.equals("response")){values.add("accept");values.add("reject");}else values.add("asis");}
        else{values.add("direct");values.add("block");for(int i=0;i<resourceGroups.length();i++)values.add(resourceGroups.optJSONObject(i).optString("name"));}
        return values.toArray(new String[0]);
    }
    private void ruleCards(String kind,JSONObject section,String phase){
        boolean dns=kind.equals("dns");String raw=dns?ResourceText.wrap("dns",section.optString("dns")):section.optString("routing");
        List<ResourceText.Entry> all=ResourceText.rules(raw,dns,phase);ArrayList<ResourceText.Entry> rules=new ArrayList<>();ResourceText.Entry fallback=null;
        for(ResourceText.Entry entry:all){if(entry.fallback())fallback=entry;else rules.add(entry);}
        LinearLayout head=card(dns?(phase.equals("request")?L10n.tr("查询规则"):L10n.tr("响应规则")):L10n.tr("匹配规则"));hint(head,dns?(phase.equals("request")?L10n.tr("按查询条件选择解析上游。"):L10n.tr("对返回结果接受、拒绝或重新选择上游。")):L10n.tr("自上而下匹配，靠前的规则优先。"));button(head,L10n.tr("添加规则"),false,()->ruleForm(kind,section,phase,null,false));
        for(int i=0;i<rules.size();i++){
            final int index=i;ResourceText.Entry entry=rules.get(i);int arrow=entry.arrow();LinearLayout c=card(String.format(Locale.ROOT,L10n.tr("规则 %02d"),i+1));
            if(arrow<0){hint(c,entry.text);hint(c,L10n.tr("自定义结构，完整文本中可编辑"));continue;}
            TextView condition=text(entry.text.substring(0,arrow).trim(),13,ink);condition.setTypeface(Typeface.MONOSPACE);c.addView(condition);c.addView(text("→  "+entry.text.substring(arrow+2).trim(),17,accent));
            paired(c,L10n.tr("编辑规则"),()->ruleForm(kind,section,phase,entry,false),L10n.tr("更多"),()->{
                ArrayList<String> options=new ArrayList<>();if(index>0)options.add(L10n.tr("上移"));if(index+1<rules.size())options.add(L10n.tr("下移"));options.add(L10n.tr("删除规则"));
                new AlertDialog.Builder(this).setTitle(L10n.tr("规则 ")+(index+1)).setItems(options.toArray(new String[0]),(d,choice)->{
                    String action=options.get(choice);if(action.equals(L10n.tr("删除规则")))confirm(L10n.tr("删除规则"),L10n.tr("将删除这条匹配规则。"),()->saveSection(kind,section,ResourceText.remove(raw,entry)));
                    else saveSection(kind,section,ResourceText.swap(raw,entry,rules.get(index+(action.equals(L10n.tr("上移"))?-1:1))));
                }).show();
            });
        }
        ResourceText.Entry last=fallback;LinearLayout end=card(L10n.tr("兜底行为"));hint(end,last==null?L10n.tr("尚未显式设置"):last.text.substring(last.text.indexOf(':')+1).trim());
        button(end,L10n.tr("设置兜底"),false,()->ruleForm(kind,section,phase,last,true));
    }
    private void ruleForm(String kind,JSONObject section,String phase,ResourceText.Entry existing,boolean fallback){
        boolean dns=kind.equals("dns");String raw=dns?ResourceText.wrap("dns",section.optString("dns")):section.optString("routing");
        LinearLayout fields=formFields();String value=existing==null?"":existing.text;int arrow=existing==null?-1:existing.arrow();
        EditText condition=fallback?null:field(fields,L10n.tr("匹配条件"),arrow<0?"":value.substring(0,arrow).trim(),true,false);
        if(condition!=null){String[] presets=dns?(phase.equals("request")?new String[]{"qname(geosite:cn)","qtype(aaaa)"}:new String[]{"ip(geoip:cn)","upstream(resolver)"}):new String[]{"domain(suffix:example.com)","dip(geoip:cn)","l4proto(udp) && dport(443)"};
            choicesTemplate(fields,condition,presets);hint(fields,L10n.tr("可组合多个条件，保存前会按完整配置校验。"));}
        String current=fallback?(existing==null?(dns?(phase.equals("response")?"accept":"asis"):"direct"):value.substring(value.indexOf(':')+1).trim()):(arrow<0?(dns?(phase.equals("response")?"accept":"asis"):"direct"):value.substring(arrow+2).trim());
        Spinner destination=choices(fields,dns?L10n.tr("解析目标 / 行为"):L10n.tr("流量出口"),current,ruleDestinations(kind,phase,raw));
        form(fallback?L10n.tr("设置兜底"):existing==null?L10n.tr("添加规则"):L10n.tr("编辑规则"),fields,()->{
            try{String target=destination.getSelectedItem().toString();String expr=condition==null?"":condition.getText().toString().trim();if(!fallback&&(expr.isEmpty()||ResourceText.operator(expr,"->")>=0))throw new Exception(L10n.tr("请填写匹配条件，出口通过下方选项选择"));
                String line=fallback?"fallback: "+target:expr+" -> "+target;
                String edited=existing==null?ResourceText.insertRule(raw,dns,phase,line):ResourceText.replace(raw,existing,line);saveSection(kind,section,edited);
            }catch(Exception e){error(e);}
        });
    }
    private void choicesTemplate(LinearLayout parent,EditText condition,String[] presets){
        button(parent,L10n.tr("使用条件模板"),false,()->new AlertDialog.Builder(this).setTitle(L10n.tr("选择条件模板")).setItems(presets,(d,index)->condition.setText(presets[index])).show());
    }
    private void option(LinearLayout parent,String title,boolean checked,String command) {
        Switch option=new Switch(this);option.setText(title);option.setTextColor(ink);option.setChecked(checked);option.setPadding(0,dp(10),0,dp(10));parent.addView(option);actions.add(option);
        option.setEnabled(status!=null&&!busy);
        option.setOnCheckedChangeListener((button,on)->task(L10n.tr("正在保存设置…"),()->module.command(command+(on?" on":" off")),s->refreshStatus(false)));
    }
    private void serviceCommand(String command) { task(L10n.tr("正在")+(command.equals("stop")?L10n.tr("停止"):L10n.tr("启动"))+L10n.tr("服务…"),()->{String result=module.command(command);api.clear();return module.status();},s->{status=s;showPage(4);}); }
    private void confirm(String title,String message,Runnable yes) {new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton(L10n.tr("取消"),null).setPositiveButton(L10n.tr("确认"),(d,w)->yes.run()).show();}
    private void textDialog(String title,String value) {ScrollView scroll=new ScrollView(this);TextView t=text(value,12,ink);t.setPadding(dp(18),dp(12),dp(18),dp(16));t.setTextIsSelectable(true);t.setTypeface(Typeface.MONOSPACE);scroll.addView(t);new AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton(L10n.tr("关闭"),null).show();}
}
