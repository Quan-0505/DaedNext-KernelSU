package io.github.quan0505.daednext;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Native read-only diagnosis. No background service, configuration writes or raw logs. */
public final class DiagnosticsActivity extends Activity {
    private Appearance theme;
    private LinearLayout content;
    private Button runButton, exportButton;
    private TextView status;
    private JSONObject report;
    private byte[] pendingExport;
    private NetworkDiagnostics runner;
    private Future<?> task;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private int generation;
    @Override protected void attachBaseContext(Context base){super.attachBaseContext(L10n.attach(base));}
    @Override public void onCreate(Bundle state){
        theme=new Appearance(this);theme.apply(this);super.onCreate(state);theme.bars(this);
        LinearLayout frame=new LinearLayout(this);frame.setOrientation(1);frame.setFitsSystemWindows(true);frame.setBackgroundColor(theme.background);setContentView(frame);
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(22),dp(12),dp(22),dp(12));frame.addView(root,new LinearLayout.LayoutParams(-1,-1));
        Button back=button(L10n.tr("‹ 返回"));root.addView(back,new LinearLayout.LayoutParams(dp(100),dp(45)));back.setOnClickListener(v->finish());
        TextView title=text(L10n.tr("网络诊断"),29,theme.ink);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);root.addView(title);
        status=text(L10n.tr("手动检查当前网络与代理路径"),13,theme.muted);root.addView(status);
        LinearLayout controls=new LinearLayout(this);controls.setOrientation(0);root.addView(controls);
        runButton=button(L10n.tr("开始检查"));exportButton=button(L10n.tr("导出诊断报告"));exportButton.setEnabled(false);
        LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,dp(49),1);first.rightMargin=dp(7);controls.addView(runButton,first);controls.addView(exportButton,new LinearLayout.LayoutParams(0,dp(49),1));
        runButton.setOnClickListener(v->start());exportButton.setOnClickListener(v->export());
        ScrollView scroll=new ScrollView(this);content=new LinearLayout(this);content.setOrientation(1);content.setPadding(0,dp(14),0,0);scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(state!=null)try{pendingExport=state.getByteArray("export");String saved=state.getString("report");if(saved!=null){report=new JSONObject(saved);render();}}catch(JSONException ignored){}
        if(report==null)notes();
    }
    private int dp(int value){return (int)(value*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String value,int size,int color){TextView view=new TextView(this);view.setText(value);view.setTextColor(color);view.setTextSize(size);view.setPadding(0,dp(6),0,dp(6));return view;}
    private Button button(String value){
        Button button=new Button(this);button.setText(value);button.setTextSize(13);button.setAllCaps(false);button.setTextColor(theme.accent);
        button.setMinHeight(0);button.setMinimumHeight(0);button.setPadding(dp(10),0,dp(10),0);button.setStateListAnimator(null);
        GradientDrawable background=new GradientDrawable();background.setColor(theme.control);background.setCornerRadius(dp(24));button.setBackground(background);return button;
    }
    private void card(String title,String description){
        LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setPadding(dp(18),dp(12),dp(18),dp(12));
        GradientDrawable background=new GradientDrawable();background.setColor(theme.card);background.setCornerRadius(dp(22));background.setStroke(dp(1),theme.border);card.setBackground(background);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=dp(12);content.addView(card,params);
        card.addView(text(title,17,theme.ink));card.addView(text(description,13,theme.muted));
    }
    private void notes(){card(L10n.tr("检查范围"),L10n.tr("使用当前 App 的网络权限和现有分流。DNS 与 HTTPS 仅发送到固定测试地址。UDP 检查只验证 DNS，不代表所有 UDP 应用均正常。"));}
    private void start(){
        cancel();final int epoch=++generation;
        report=null;pendingExport=null;exportButton.setEnabled(false);runButton.setEnabled(false);content.removeAllViews();notes();
        status.setText(L10n.tr("正在检查，约需 10–30 秒…"));
        final NetworkDiagnostics active=new NetworkDiagnostics(this);runner=active;
        task=worker.submit(()->{
            JSONObject value=null;
            try{value=active.run();}catch(Exception ignored){}finally{active.cancel();}
            final JSONObject completed=value;
            main.post(()->{
                if(epoch!=generation||isFinishing()||isDestroyed())return;
                runner=null;task=null;runButton.setEnabled(true);
                if(completed==null){status.setText(L10n.tr("检查未完成，请确认 Root 授权后重试"));return;}
                report=completed;render();
            });
        });
    }
    private void cancel(){
        generation++;if(runner!=null){runner.cancel();runner=null;}
        if(task!=null){task.cancel(true);task=null;}
    }
    private void render(){
        content.removeAllViews();exportButton.setEnabled(true);
        String sampled=report.optString("sampledAt");
        try{sampled=java.time.Instant.parse(sampled).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"));}catch(Exception ignored){}
        status.setText(L10n.tr("采样时间 · ")+sampled);
        String path=report.optBoolean("policyPaused")?L10n.tr("Wi-Fi 策略直连，本机代理未接管。海外连接结果反映当前上游网络。"):report.optBoolean("runtime")?L10n.tr("本机代理运行中，连接按现有路由执行。探测可达性与单连接出口认证分别判断。"):L10n.tr("本机代理未运行，探测结果反映当前系统网络。");
        if(report.optBoolean("networkChanged"))path=L10n.tr("检查期间发生切网，本轮结果请在网络稳定后重测。");
        card(L10n.tr("当前接管状态"),path);
        JSONObject wg=report.optJSONObject("wireguard");String mode=wg==null?"unavailable":wg.optString("mode");
        card(L10n.tr("WireGuard 与 VPN"),tunnel(mode)+(report.optBoolean("androidVpnVisible")?L10n.tr("\n检测到 Android VPN 网络，请结合当前接管状态判断。"):""));
        String privateDns=report.optString("privateDns","unknown");
        card(L10n.tr("私人 DNS"),privateDns.equals("off")?L10n.tr("关闭"):privateDns.equals("opportunistic")?L10n.tr("自动"):privateDns.equals("hostname")?L10n.tr("指定提供商"):privateDns.equals("default")?L10n.tr("系统默认"):L10n.tr("未取得有效证据"));
        JSONArray list=report.optJSONArray("checks");
        if(list!=null)for(int i=0;i<list.length();i++){
            JSONObject row=list.optJSONObject(i);if(row==null)continue;
            String detail=outcome(row.optString("status"));
            if(row.optLong("elapsedMs")>0)detail+=" · "+row.optLong("elapsedMs")+" ms";
            if(row.has("httpCode"))detail+=" · HTTP "+row.optInt("httpCode");
            card(label(row.optString("key")),detail);
        }
        notes();card(L10n.tr("报告内容"),L10n.tr("只导出本页的检查结果、时间和状态，不含节点、订阅、SSID、IP、公钥、账户或完整日志。"));
    }
    private String tunnel(String mode){
        switch(mode){
            case "none":return L10n.tr("未发现内核 WireGuard 接口。");
            case "inactive":return L10n.tr("WireGuard 接口已关闭。");
            case "split":return L10n.tr("WG 分流路由已配置，公网路由样本经其他接口。接口存在不会触发自动暂停。");
            case "public":return L10n.tr("公网路由样本进入 WG，请检查是否需要全局隧道。这里只报告状态。");
            case "policy":return L10n.tr("发现 WG 默认或半默认策略路由，可能影响部分应用；公网样本尚不足以确认范围。");
            case "unavailable":return L10n.tr("模块缺少 network-snapshot 接口或 Root 读取失败，请升级配套模块后重试。");
            default:return L10n.tr("WG 已启用，但现有路由证据不足，暂无法确认分流范围。");
        }
    }
    private String label(String key){switch(key){case "service":return L10n.tr("后台服务");case "ebpf":return L10n.tr("eBPF 挂载后置检查");case "dns":return L10n.tr("系统 DNS 解析");case "udpDns":return L10n.tr("UDP DNS · 223.5.5.5");case "domestic":return L10n.tr("国内 HTTPS · 百度");default:return L10n.tr("海外 HTTPS · Google 204");}}
    private String outcome(String key){switch(key){case "pass":return L10n.tr("通过");case "skipped":return L10n.tr("当前未接管，跳过");case "timeout":return L10n.tr("超时");case "httpError":return L10n.tr("HTTP 响应不符合预期");case "tlsError":return L10n.tr("TLS 验证失败");case "unavailable":return L10n.tr("未取得有效证据");default:return L10n.tr("检查失败");}}
    private void export(){
        if(report==null)return;
        pendingExport=(report.toString()+"\n").getBytes(StandardCharsets.UTF_8);
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"DaedNext-diagnostics.json");
        try{startActivityForResult(intent,700);}catch(ActivityNotFoundException unavailable){pendingExport=null;status.setText(L10n.tr("系统文件选择器不可用"));}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=700)return;
        byte[] bytes=pendingExport;pendingExport=null;
        if(result!=RESULT_OK||data==null||data.getData()==null||bytes==null)return;
        try(OutputStream stream=getContentResolver().openOutputStream(data.getData(),"wt")){
            if(stream==null)throw new IOException();stream.write(bytes);status.setText(L10n.tr("诊断报告已导出"));
        }catch(IOException error){status.setText(L10n.tr("报告导出失败"));}
    }
    @Override protected void onSaveInstanceState(Bundle state){if(report!=null)state.putString("report",report.toString());if(pendingExport!=null)state.putByteArray("export",pendingExport);super.onSaveInstanceState(state);}
    @Override protected void onStop(){if(task!=null){cancel();runButton.setEnabled(true);status.setText(L10n.tr("已停止检查，返回后可重新开始"));}super.onStop();}
    @Override protected void onDestroy(){cancel();worker.shutdownNow();main.removeCallbacksAndMessages(null);super.onDestroy();}
}
