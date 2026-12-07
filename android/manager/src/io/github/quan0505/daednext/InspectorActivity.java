package io.github.quan0505.daednext;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** Native tools backed by negotiated core resources. No guessed traffic attribution. */
public final class InspectorActivity extends Activity {
    private Appearance theme;
    private LinearLayout content;
    private TextView title, message;
    private final ApiClient api=new ApiClient(new ModuleClient());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private JSONObject capabilities;
    private int epoch;
    private boolean visible,busy;
    private String page="menu";
    private EditText editor;
    private JSONObject editing;
    private String editingKind;
    private final Set<Long> selected=new LinkedHashSet<>();
    private final ArrayList<JSONObject> nodes=new ArrayList<>();
    private final Map<Long,Long> latency=new HashMap<>();
    private LinearLayout nodeRows;
    private String nodeFilter="";
    private boolean sortLatency;
    private interface Read { JSONObject run() throws Exception; }
    private interface Done { void accept(JSONObject value) throws Exception; }
    @Override protected void attachBaseContext(Context base){super.attachBaseContext(L10n.attach(base));}
    @Override public void onCreate(Bundle state){
        theme=new Appearance(this);theme.apply(this);super.onCreate(state);theme.bars(this);
        LinearLayout frame=column();frame.setFitsSystemWindows(true);frame.setBackgroundColor(theme.background);setContentView(frame);
        LinearLayout root=column();root.setPadding(dp(20),dp(12),dp(20),dp(12));frame.addView(root,new LinearLayout.LayoutParams(-1,-1));
        action(root,L10n.tr("‹ 返回"),()->{if(page.equals("menu"))finish();else menu();});
        title=text(L10n.tr("网络工具"),27,theme.ink);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);root.addView(title);
        message=text("",12,theme.muted);root.addView(message);
        ScrollView scroll=new ScrollView(this);content=column();scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(state!=null){editingKind=state.getString("kind");String saved=state.getString("editing");try{if(saved!=null)editing=new JSONObject(saved);}catch(Exception ignored){}}
        menu();
        load(()->{try{return api.inspectorGet("inspector/capabilities");}catch(Exception unavailable){return new JSONObject().put("unavailable",true);}},v->{capabilities=v.optBoolean("unavailable")?null:v;String entry=getIntent().getStringExtra("tool");if(state!=null&&editing!=null){edit(editingKind,editing,state.getString("draft"));}else if(entry!=null)open(entry);else menu();});
    }
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(1);return v;}
    private TextView text(String value,int size,int color){TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);v.setPadding(0,dp(5),0,dp(5));v.setTextIsSelectable(true);return v;}
    private LinearLayout card(String label,String hint){LinearLayout c=column();c.setPadding(dp(17),dp(12),dp(17),dp(12));GradientDrawable bg=new GradientDrawable();bg.setColor(theme.card);bg.setCornerRadius(dp(22));bg.setStroke(dp(1),theme.border);c.setBackground(bg);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(12);content.addView(c,p);c.addView(text(label,17,theme.ink));if(!hint.isEmpty())c.addView(text(hint,13,theme.muted));return c;}
    private Button action(LinearLayout parent,String label,Runnable run){Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setTextColor(theme.accent);b.setStateListAnimator(null);GradientDrawable bg=new GradientDrawable();bg.setColor(theme.control);bg.setCornerRadius(dp(24));b.setBackground(bg);LinearLayout.LayoutParams p=parent.getOrientation()==0?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2);p.leftMargin=dp(3);p.rightMargin=dp(3);p.topMargin=dp(7);p.bottomMargin=dp(5);b.setMinHeight(dp(48));parent.addView(b,p);b.setOnClickListener(v->{if(!busy)run.run();});return b;}
    private LinearLayout horizontal(LinearLayout parent){LinearLayout row=new LinearLayout(this);row.setOrientation(0);parent.addView(row);return row;}
    private EditText field(LinearLayout parent,String label,String value,boolean multi){parent.addView(text(label,13,theme.muted));EditText v=new EditText(this);v.setText(value);v.setTextColor(theme.ink);v.setTextSize(14);v.setSingleLine(!multi);v.setMinLines(multi?9:1);v.setGravity(Gravity.TOP);v.setPadding(dp(10),dp(10),dp(10),dp(10));if(multi)v.setTypeface(Typeface.MONOSPACE);parent.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;}
    private Spinner choice(LinearLayout parent,String[] values){Spinner v=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,values);v.setAdapter(a);parent.addView(v);return v;}
    private void reset(String name,String heading){epoch++;busy=false;main.removeCallbacksAndMessages(null);page=name;content.removeAllViews();title.setText(heading);message.setText("");editor=null;}
    private void load(Read read,Done done){if(busy)return;busy=true;message.setText(L10n.tr("正在读取…"));final int generation=epoch;worker.submit(()->{JSONObject value=null;Exception error=null;try{value=read.run();}catch(Exception e){error=e;}final JSONObject result=value;final Exception problem=error;main.post(()->{if(generation!=epoch||isDestroyed()||isFinishing())return;busy=false;if(problem!=null){message.setText(L10n.tr("操作失败，配置未自动重发：")+problem.getMessage());return;}message.setText("");try{done.accept(result);}catch(Exception e){message.setText(e.getMessage());}});});}
    private boolean offered(String key){JSONObject resources=capabilities==null?null:capabilities.optJSONObject("resources");JSONObject item=resources==null?null:resources.optJSONObject(key);return item!=null&&item.optBoolean("available");}
    private void menu(){reset("menu",L10n.tr("网络工具"));
        String[] keys={"trace","connections","nodes","config","dns","capabilities"};String[] names={L10n.tr("分流查询器"),L10n.tr("连接观察"),L10n.tr("节点批量操作"),L10n.tr("配置校验与历史"),L10n.tr("DNS 排查"),L10n.tr("功能能力")};
        for(int i=0;i<keys.length;i++){final String key=keys[i];action(card(names[i],""),L10n.tr("打开"),()->open(key));}
        if(capabilities==null)card(L10n.tr("配套模块能力尚未确认"),L10n.tr("高级查询需要新版核心接口。节点批量管理可使用现有接口。"));
    }
    private void open(String key){String resource=key.equals("trace")?"routingTrace":key.equals("config")?"configHistory":key.equals("dns")?"dnsQuery":key;
        if(!key.equals("nodes")&&!key.equals("capabilities")&&!key.equals("menu")&&!offered(resource)){message.setText(L10n.tr("当前模块未提供此功能，请升级配套核心后重试。"));return;}
        switch(key){case "menu":menu();break;case "trace":trace();break;case "connections":observe(false);break;case "dns":dns();break;case "nodes":batch();break;case "config":configs();break;default:capabilities();}
    }
    private void capabilities(){reset("capabilities",L10n.tr("功能能力"));if(capabilities==null){card(L10n.tr("未协商"),L10n.tr("当前模块未提供此功能，请升级配套核心后重试。"));action(content,L10n.tr("重新检测"),()->load(()->api.inspectorGet("inspector/capabilities"),v->{capabilities=v;capabilities();}));return;}
        JSONObject resources=capabilities.optJSONObject("resources");if(resources!=null){Iterator<String> keys=resources.keys();while(keys.hasNext()){String key=keys.next();JSONObject v=resources.optJSONObject(key);card(key,v!=null&&v.optBoolean("available")?L10n.tr("可用"):L10n.tr("不可用"));}}
        card(L10n.tr("观察范围"),L10n.tr("连接观察只包含本核心看见的近期事件，不能覆盖内核直连或其他 VPN 的全部连接。"));
    }
    private void trace(){reset("trace",L10n.tr("分流查询器"));LinearLayout c=card(L10n.tr("输入连接条件"),L10n.tr("使用已保存配置预演，不是实际连接或节点可用性证明。目标 IP 必填，可先在 DNS 排查中查询。未填的来源条件按未知处理。"));
        EditText domain=field(c,L10n.tr("域名（可选）"),"",false),ip=field(c,L10n.tr("目标 IP"),"",false),port=field(c,L10n.tr("目标端口"),"443",false);Spinner proto=choice(c,new String[]{"tcp","udp"});
        EditText source=field(c,L10n.tr("来源 IP（可选）"),"",false),sourcePort=field(c,L10n.tr("来源端口（可选）"),"",false),process=field(c,L10n.tr("进程名（可选）"),"",false),dscp=field(c,"DSCP", "",false);
        LinearLayout results=column();content.addView(results);
        action(c,L10n.tr("查询分流"),()->{try{JSONObject input=new JSONObject().put("domain",domain.getText().toString().trim()).put("ip",ip.getText().toString().trim()).put("port",Integer.parseInt(port.getText().toString())).put("network",proto.getSelectedItem()).put("sourceIp",source.getText().toString().trim()).put("process",process.getText().toString().trim());if(sourcePort.length()>0)input.put("sourcePort",Integer.parseInt(sourcePort.getText().toString()));if(dscp.length()>0)input.put("dscp",Integer.parseInt(dscp.getText().toString()));load(()->api.inspectorPost("inspector/routing/trace",input),v->{results.removeAllViews();results.addView(text(L10n.tr("目标出口 · ")+v.optString("outbound"),22,theme.accent));results.addView(text(L10n.tr("命中规则 · ")+v.optString("rule"),15,theme.ink));results.addView(text("mark: "+v.optLong("mark")+" · must: "+v.optBoolean("must"),13,theme.muted));});}catch(Exception e){message.setText(L10n.tr("请检查 IP、端口与数字字段。"));}});
    }
    private void observe(boolean dns){reset(dns?"dnsEvents":"connections",dns?L10n.tr("DNS 观察"):L10n.tr("连接观察"));card(L10n.tr("按需观察"),L10n.tr("每次最多显示 128 条近期事件；离开页面停止续期，核心观察自动到期。空列表不代表没有联网。"));action(content,L10n.tr("重新开始观察"),()->observe(dns));LinearLayout rows=column();content.addView(rows);refreshEvents(dns,rows,epoch);}
    private void refreshEvents(boolean dns,LinearLayout rows,int generation){load(()->api.inspectorGet(dns?"inspector/dns/events":"inspector/connections"),v->{rows.removeAllViews();JSONObject active=v.optJSONObject("activeTcp");if(active!=null){rows.addView(text(L10n.tr("活动 TCP · ")+active.optInt("total"),18,theme.accent));JSONArray live=active.optJSONArray("items");if(live!=null)for(int i=0;i<live.length();i++){JSONObject flow=live.getJSONObject(i);rows.addView(text(flow.optString("destination")+"\n"+flow.optString("peer"),14,theme.ink));}rows.addView(text(L10n.tr("近期 TCP / UDP 事件"),17,theme.accent));}JSONArray items=v.optJSONArray("items");if(items==null||items.length()==0)rows.addView(text(L10n.tr("等待新事件，请使用需要排查的应用。"),14,theme.muted));else for(int i=0;i<items.length();i++){JSONObject e=items.getJSONObject(i);String label=e.optString("qname",e.optString("sniffed_domain"));if(label.isEmpty())label=e.optString("original_dst",e.optString("peer"));LinearLayout row=column();row.setPadding(0,dp(8),0,dp(8));row.addView(text(label,16,theme.ink));row.addView(text(eventLabel(e.optString("event"))+" · "+e.optString("outbound",e.optString("upstream")),13,theme.accent));row.addView(text(time(e.optLong("observedAt"))+" · "+e.optString("original_dst",e.optString("cache")),12,theme.muted));rows.addView(row);}if(visible&&generation==epoch)main.postDelayed(()->{if(visible&&generation==epoch)refreshEvents(dns,rows,generation);},2500);});}
    private String eventLabel(String event){switch(event){case "tcp_route_chosen":return L10n.tr("TCP 出口选择");case "udp_route_chosen":return L10n.tr("UDP 出口选择");case "tcp_connection_finished":return L10n.tr("TCP 已结束");case "dns_query_completed":return L10n.tr("DNS 查询");default:return event;}}
    private String historyTime(String utc){try{return java.time.LocalDateTime.parse(utc.replace(' ','T')).atOffset(java.time.ZoneOffset.UTC).atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"));}catch(Exception e){return utc;}}
    private String time(long seconds){return new java.text.SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(new java.util.Date(seconds*1000));}
    private void dns(){reset("dns",L10n.tr("DNS 排查"));LinearLayout c=card(L10n.tr("使用核心 DNS 查询"),L10n.tr("查询当前运行时的 DNS 方案，显示缓存、规则、上游与响应。策略直连或核心停止时不可执行；查询可能更新正常 DNS 缓存。"));EditText domain=field(c,L10n.tr("域名"),"",false);Spinner type=choice(c,new String[]{"A","AAAA","HTTPS","TXT"});LinearLayout results=column();content.addView(results);
        action(c,L10n.tr("执行 DNS 查询"),()->{try{JSONObject input=new JSONObject().put("domain",domain.getText().toString().trim()).put("type",type.getSelectedItem());load(()->api.inspectorPost("inspector/dns/query",input),v->{results.removeAllViews();results.addView(text("RCODE "+v.optInt("rcode")+" · "+v.optLong("elapsedMs")+" ms",18,theme.accent));results.addView(text(L10n.tr("缓存 · ")+v.optString("cache")+"\n"+L10n.tr("上游 · ")+v.optString("upstream")+"\n"+L10n.tr("查询规则 · ")+v.optString("requestRouting")+"\n"+L10n.tr("响应规则 · ")+v.optString("responseRouting"),14,theme.ink));JSONArray answers=v.optJSONArray("answers");if(answers!=null)for(int i=0;i<answers.length();i++){JSONObject a=answers.getJSONObject(i);results.addView(text(a.optString("name")+" · "+a.optInt("type")+" · TTL "+a.optInt("ttl")+"\n"+(a.isNull("value")?L10n.tr("此记录类型仅显示元数据"):a.optString("value")),14,theme.ink));}});}catch(Exception e){message.setText(e.getMessage());}});
        action(c,L10n.tr("观察 DNS 事件"),()->observe(true));
    }
    private void batch(){reset("nodes",L10n.tr("节点批量操作"));LinearLayout tools=card(L10n.tr("筛选与选择"),L10n.tr("选择跨筛选保留；只操作明确勾选的节点。测速不会自动应用配置。"));EditText filter=field(tools,L10n.tr("搜索节点或订阅编号"),nodeFilter,false);LinearLayout r1=horizontal(tools),r2=horizontal(tools),r3=horizontal(tools),r4=horizontal(tools);action(r1,L10n.tr("切换名称 / 延迟排序"),()->{sortLatency=!sortLatency;drawNodes();});action(r1,L10n.tr("选择当前筛选结果"),()->{for(JSONObject n:nodes)if(matches(n))selected.add(n.optLong("id"));drawNodes();});action(r2,L10n.tr("清空选择"),()->{selected.clear();drawNodes();});action(r2,L10n.tr("批量测速"),()->withSelection(ids->load(()->api.post("nodes/latencies",new JSONObject().put("nodeIds",ids)),v->message.setText(L10n.tr("已提交测速，刷新查看结果。")))));action(r3,L10n.tr("加入群组"),()->withSelection(ids->pickGroup(ids)));action(r3,L10n.tr("删除所选节点"),()->withSelection(ids->new AlertDialog.Builder(this).setTitle(L10n.tr("删除所选节点" )).setMessage(L10n.tr("将删除所选节点及其关联。此操作不能通过配置历史恢复。")+" ("+ids.length()+")").setNegativeButton(L10n.tr("取消"),null).setPositiveButton(L10n.tr("删除"),(d,w)->load(()->api.delete("nodes",new JSONObject().put("ids",ids)),v->{selected.clear();batch();})).show()));action(r4,L10n.tr("批量导入并加入群组"),this::importBatch);action(r4,L10n.tr("刷新"),this::batch);nodeRows=column();content.addView(nodeRows);
        filter.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){nodeFilter=s.toString();drawNodes();}public void afterTextChanged(Editable e){}});
        load(()->{JSONObject v=new JSONObject();JSONArray all=api.get("nodes").optJSONArray("items"),more=api.get("nodes?independent=false").optJSONArray("items");if(all==null)all=new JSONArray();Set<Long> seen=new HashSet<>();for(int i=0;i<all.length();i++)seen.add(all.getJSONObject(i).getLong("id"));if(more!=null)for(int i=0;i<more.length();i++)if(seen.add(more.getJSONObject(i).getLong("id")))all.put(more.get(i));return v.put("items",all).put("latencies",api.get("nodes/latencies"));},v->{nodes.clear();latency.clear();JSONArray all=v.getJSONArray("items"),times=v.getJSONObject("latencies").optJSONArray("items");for(int i=0;i<all.length();i++)nodes.add(all.getJSONObject(i));if(times!=null)for(int i=0;i<times.length();i++){JSONObject t=times.getJSONObject(i);if(t.optBoolean("alive")&&t.optLong("latencyMs",-1)>=0)latency.put(t.getLong("id"),t.getLong("latencyMs"));}Set<Long> existing=new HashSet<>();for(JSONObject n:nodes)existing.add(n.optLong("id"));selected.retainAll(existing);drawNodes();});
    }
    private boolean matches(JSONObject n){return (n.optString("name")+" "+n.optString("subscriptionId")).toLowerCase(Locale.ROOT).contains(nodeFilter.toLowerCase(Locale.ROOT));}
    private void drawNodes(){if(nodeRows==null)return;nodeRows.removeAllViews();ArrayList<JSONObject> ordered=new ArrayList<>(nodes);ordered.sort((a,b)->{if(sortLatency){int c=Long.compare(latency.getOrDefault(a.optLong("id"),Long.MAX_VALUE),latency.getOrDefault(b.optLong("id"),Long.MAX_VALUE));if(c!=0)return c;}return a.optString("name").compareToIgnoreCase(b.optString("name"));});for(JSONObject n:ordered)if(matches(n)){long id=n.optLong("id");CheckBox box=new CheckBox(this);box.setTextColor(theme.ink);box.setText(n.optString("name")+" · "+(latency.containsKey(id)?latency.get(id)+" ms":"—"));box.setChecked(selected.contains(id));box.setOnCheckedChangeListener((b,on)->{if(on)selected.add(id);else selected.remove(id);});nodeRows.addView(box);}}
    private interface Selection {void run(JSONArray ids);}
    private void withSelection(Selection run){if(selected.isEmpty()){message.setText(L10n.tr("请先选择节点"));return;}run.run(new JSONArray(selected));}
    private void pickGroup(JSONArray ids){load(()->api.get("groups?summary=true"),v->{JSONArray list=v.optJSONArray("items");if(list==null||list.length()==0){message.setText(L10n.tr("请先创建群组"));return;}String[] names=new String[list.length()];for(int i=0;i<names.length;i++)names[i]=list.getJSONObject(i).optString("name");new AlertDialog.Builder(this).setTitle(L10n.tr("加入群组")).setItems(names,(d,index)->{long id=list.optJSONObject(index).optLong("id");load(()->api.post("groups/"+id+"/nodes",new JSONObject().put("nodeIds",ids)),result->message.setText(L10n.tr("已加入群组，应用配置后生效。")));}).show();});}
    private void importBatch(){
        LinearLayout form=column();form.setPadding(dp(20),0,dp(20),0);
        EditText links=field(form,L10n.tr("每行一个节点链接"),"",true);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(L10n.tr("批量导入并加入群组")).setView(form).setNegativeButton(L10n.tr("取消"),null).setPositiveButton(L10n.tr("导入"),null).create();
        dialog.setOnShowListener(shown->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(clicked->{
            if(busy)return;final String raw=links.getText().toString();
            load(()->{JSONArray args=new JSONArray();for(String line:raw.split("\\r?\\n"))if(!line.trim().isEmpty()){
                if(args.length()>=200)throw new Exception(L10n.tr("每次最多导入 200 个节点"));
                args.put(new JSONObject().put("link",line.trim()));
            }if(args.length()==0)throw new Exception(L10n.tr("请填写节点链接"));return api.post("nodes",new JSONObject().put("args",args));},v->{
                JSONArray items=v.optJSONArray("items"),ids=new JSONArray();int failures=0;
                if(items!=null)for(int i=0;i<items.length();i++){JSONObject n=items.getJSONObject(i).optJSONObject("node");if(n!=null)ids.put(n.getLong("id"));else failures++;}
                dialog.dismiss();String summary=L10n.tr("导入成功 / 失败：")+ids.length()+" / "+failures;
                new AlertDialog.Builder(this).setTitle(L10n.tr("导入结果")).setMessage(summary).setNegativeButton(L10n.tr("完成"),null).setPositiveButton(L10n.tr("加入群组"),(d,w)->{if(ids.length()>0)pickGroup(ids);}).show();
                message.setText(summary);
            });
        }));dialog.show();
    }

    private String key(String kind){return kind.equals("configs")?"global":kind.equals("dns")?"dns":"routing";}
    private void configs(){reset("config",L10n.tr("配置校验与历史"));card(L10n.tr("保存与应用分开"),L10n.tr("编辑全局配置、DNS 或路由；保存前校验完整候选配置并检查版本。历史恢复先载入草稿，不会自动应用。"));load(()->new JSONObject().put("configs",api.get("configs")).put("dns",api.get("dns")).put("routings",api.get("routings")),v->{for(String kind:new String[]{"configs","dns","routings"}){JSONArray items=v.getJSONObject(kind).optJSONArray("items");if(items!=null)for(int i=0;i<items.length();i++){JSONObject item=items.getJSONObject(i);action(card(item.optString("name"),kind+" · v"+item.optLong("version")),L10n.tr("编辑与历史"),()->load(()->api.get(kind+"/"+item.getLong("id")),full->edit(kind,full,null)));}}});}
    private void edit(String kind,JSONObject item,String draft){reset("editor",item.optString("name"));editingKind=kind;editing=item;LinearLayout c=card(L10n.tr("完整方案"),L10n.tr("校验错误会定位到候选配置的行列；恢复历史只替换草稿，保存后仍需单独应用配置。"));editor=field(c,L10n.tr("配置原文"),draft==null?item.optString(key(kind)):draft,true);EditText current=editor;TextView diagnostic=text("",13,theme.danger);c.addView(diagnostic);
        action(c,L10n.tr("校验配置"),()->validateEditor(kind,item,current,diagnostic,false));action(c,L10n.tr("校验并保存"),()->validateEditor(kind,item,current,diagnostic,true));action(c,L10n.tr("查看历史"),()->history(kind,item,current));
    }
    private void validateEditor(String kind,JSONObject item,EditText source,TextView diagnostic,boolean save){String raw=source.getText().toString();load(()->{String full=api.get("user/me/dae-config-file").getString("content"),section=key(kind);ResourceText.Block block=ResourceText.block(full,section,0,full.length());String wrapped=ResourceText.wrap(section,raw);int start=block==null?full.length()+1:block.start;String candidate=block==null?full+"\n"+wrapped:full.substring(0,block.start)+wrapped+full.substring(block.close+1);JSONObject result=api.inspectorPost("inspector/config/validate",new JSONObject().put("content",candidate));result.put("prefixLines",candidate.substring(0,start).split("\n",-1).length-1).put("wrapped",ResourceText.block(raw,section,0,raw.length())==null);if(save&&result.optBoolean("valid")){JSONObject body=new JSONObject().put(section,raw).put("expectedVersion",item.getLong("version"));result.put("saved",api.patch(kind+"/"+item.getLong("id"),body));}return result;},v->{if(v.optBoolean("valid")){diagnostic.setText(L10n.tr("校验通过"));JSONObject saved=v.optJSONObject("saved");if(saved!=null){editing=saved;edit(kind,saved,null);message.setText(L10n.tr("已保存，应用配置后生效"));}}else{JSONObject d=v.optJSONObject("diagnostic");diagnostic.setText(d==null?L10n.tr("配置校验失败"):d.optString("message"));if(d!=null&&!d.isNull("line")){int line=d.optInt("line")-v.optInt("prefixLines")-(v.optBoolean("wrapped")?1:0);int offset=InspectorText.position(raw,line,d.optInt("column",1));if(offset>=0){source.requestFocus();source.setSelection(offset);}}}});}
    private void history(String kind,JSONObject item,EditText source){long id=item.optLong("id");load(()->api.inspectorGet(kind+"/"+id+"/history"),v->{JSONArray items=v.optJSONArray("items");if(items==null||items.length()==0){message.setText(L10n.tr("暂无历史，更新后首次修改会自动记录。"));return;}String[] names=new String[items.length()];for(int i=0;i<names.length;i++){JSONObject r=items.getJSONObject(i);names[i]=historyTime(r.optString("createdAt"))+" · v"+r.optLong("version");}new AlertDialog.Builder(this).setTitle(L10n.tr("选择历史版本")).setItems(names,(d,index)->{long revision=items.optJSONObject(index).optLong("id");load(()->api.inspectorGet(kind+"/"+id+"/history?revision="+revision),details->{JSONArray rows=details.optJSONArray("items");if(rows==null||rows.length()==0){message.setText(L10n.tr("历史版本已过期，请刷新。"));return;}String raw=rows.getJSONObject(0).getString("content");new AlertDialog.Builder(this).setTitle(L10n.tr("历史内容预览")).setMessage(L10n.tr("当前草稿 → 历史版本（− 删除，+ 添加）")+"\n"+InspectorText.difference(source.getText().toString(),raw)).setNegativeButton(L10n.tr("取消"),null).setPositiveButton(L10n.tr("载入草稿"),(dialog,w)->source.setText(raw)).show();});}).show();});}
    @Override protected void onSaveInstanceState(Bundle state){if(editor!=null&&editing!=null){state.putString("kind",editingKind);state.putString("editing",editing.toString());state.putString("draft",editor.getText().toString());}super.onSaveInstanceState(state);}
    @Override protected void onStart(){super.onStart();visible=true;if(page.equals("connections"))observe(false);else if(page.equals("dnsEvents"))observe(true);}
    @Override protected void onStop(){visible=false;super.onStop();}
    @Override protected void onDestroy(){epoch++;worker.shutdownNow();main.removeCallbacksAndMessages(null);super.onDestroy();}
}
