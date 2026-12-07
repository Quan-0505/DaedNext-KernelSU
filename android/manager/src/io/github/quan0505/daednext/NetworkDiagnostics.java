package io.github.quan0505.daednext;

import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** User-initiated, read-only app-UID probes. Report fields are explicitly allowlisted. */
final class NetworkDiagnostics {
    private final Context context;
    private final ModuleClient module = new ModuleClient();
    private final ApiClient api = new ApiClient(module);
    private final ExecutorService probes = Executors.newFixedThreadPool(5, runnable -> {
        Thread thread = new Thread(runnable,"network-diagnostic");
        thread.setDaemon(true); return thread;
    });
    private final Set<Closeable> sockets = Collections.synchronizedSet(new HashSet<>());
    private final Set<HttpURLConnection> connections = Collections.synchronizedSet(new HashSet<>());
    private volatile boolean cancelled;

    NetworkDiagnostics(Context context) { this.context=context.getApplicationContext(); }
    void cancel() {
        cancelled=true; probes.shutdownNow();
        synchronized(sockets){for(Closeable socket:sockets)try{socket.close();}catch(IOException ignored){}}
        synchronized(connections){for(HttpURLConnection connection:connections)connection.disconnect();}
    }
    private void checkCancelled() throws InterruptedException {
        if(cancelled || Thread.currentThread().isInterrupted())throw new InterruptedException();
    }
    JSONObject run() throws Exception {
        long started=System.currentTimeMillis();
        JSONObject result=new JSONObject().put("schemaVersion",1).put("sampledAt",java.time.Instant.now().toString());
        JSONArray checks=new JSONArray();result.put("checks",checks);
        ConnectivityManager manager=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network current=manager.getActiveNetwork();
        NetworkCapabilities capabilities=manager.getNetworkCapabilities(current);
        result.put("network",capabilities==null?"unknown":capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)?"vpn":capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)?"wifi":capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)?"cellular":"other");
        boolean vpn=false;
        for(Network network:manager.getAllNetworks()){
            NetworkCapabilities observed=manager.getNetworkCapabilities(network);
            vpn |= observed!=null && observed.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        }
        result.put("androidVpnVisible",vpn);
        JSONObject status=null;
        try{
            status=module.status();
            JSONObject ready=status.optJSONObject("readiness");
            result.put("service",status.optLong("pid",0)>0).put("runtime",ready!=null && ready.optBoolean("runtimeRunning"))
                .put("policyPaused",ready!=null && ready.optBoolean("networkPolicyPaused"));
            checks.put(row("service",status.optLong("pid",0)>0?"pass":"fail",0));
        }catch(Exception unavailable){checks.put(row("service","unavailable",0));}
        checkCancelled();
        try{
            TunnelRoutes routes=new TunnelRoutes(module.command("network-snapshot "+android.os.Process.myUid()));
            JSONObject tunnel=new JSONObject().put("mode",routes.mode).put("interfaceCount",routes.wireguard.size())
                .put("activeCount",routes.activeWireguard.size()).put("publicV4ViaWG",routes.activeWireguard.contains(routes.ipv4))
                .put("publicV6ViaWG",routes.activeWireguard.contains(routes.ipv6));
            result.put("wireguard",tunnel);
            String dns=routes.part("privateDns").trim();
            result.put("privateDns",dns.equals("null")?"default":Arrays.asList("off","opportunistic","hostname").contains(dns)?dns:"unknown");
        }catch(Exception unavailable){result.put("wireguard",new JSONObject().put("mode","unavailable"));}
        checkCancelled();
        if(status!=null && status.optLong("pid",0)>0){
            // Read on a separate deadline so an older/unresponsive API cannot stall diagnosis.
            Future<JSONObject> overview=probes.submit(()->api.diagnosticOverview());
            try{
                JSONObject runtime=overview.get(7,TimeUnit.SECONDS).optJSONObject("runtime");
                JSONObject postflight=runtime==null?null:runtime.optJSONObject("residentDatapathBindingPostflight");
                JSONArray bindings=postflight==null?null:postflight.optJSONArray("checks");
                boolean all=bindings!=null && bindings.length()>0;
                boolean failed=false;
                if(bindings!=null)for(int i=0;i<bindings.length();i++){
                    JSONObject binding=bindings.optJSONObject(i);
                    String observed=binding==null?"":binding.optString("status");
                    all &= "pass".equals(observed);
                    failed |= "fail".equals(observed)||"error".equals(observed);
                }
                String bindingStatus=result.optBoolean("policyPaused")?"skipped":result.optBoolean("runtime")?(all?"pass":failed?"fail":"unavailable"):"unavailable";
                checks.put(row("ebpf",bindingStatus,0));
                String backend=runtime==null?"":runtime.optString("attachBackend");
                if(Arrays.asList("tcx","tc","auto").contains(backend))result.put("backend",backend);
            }catch(Exception unavailable){checks.put(row("ebpf","unavailable",0));}
            finally{overview.cancel(true);}
        }
        Map<String,Future<JSONObject>> pending=new LinkedHashMap<>();
        pending.put("dns",probes.submit(()->systemDns()));
        pending.put("udpDns",probes.submit(()->udpDns()));
        pending.put("domestic",probes.submit(()->https("domestic","https://www.baidu.com/")));
        pending.put("overseas",probes.submit(()->https("overseas","https://www.google.com/generate_204")));
        long deadline=SystemClock.elapsedRealtime()+14000;
        for(Map.Entry<String,Future<JSONObject>> entry:pending.entrySet()){
            checkCancelled();
            try{checks.put(entry.getValue().get(Math.max(1,deadline-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS));}
            catch(TimeoutException timeout){entry.getValue().cancel(true);checks.put(row(entry.getKey(),"timeout",0));}
            catch(ExecutionException failed){checks.put(row(entry.getKey(),"fail",0));}
        }
        checkCancelled();
        Network end=manager.getActiveNetwork();
        result.put("networkChanged",!Objects.equals(current,end)).put("durationMs",System.currentTimeMillis()-started);
        api.clear();
        return result;
    }
    static JSONObject row(String key,String outcome,long elapsed) throws JSONException {
        return new JSONObject().put("key",key).put("status",outcome).put("elapsedMs",elapsed);
    }
    private JSONObject systemDns() throws Exception {
        long start=SystemClock.elapsedRealtime();
        InetAddress[] addresses=InetAddress.getAllByName("www.baidu.com");
        return row("dns",addresses.length>0?"pass":"fail",SystemClock.elapsedRealtime()-start);
    }
    private JSONObject https(String key,String url) throws Exception {
        checkCancelled();
        long start=SystemClock.elapsedRealtime();
        HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection(java.net.Proxy.NO_PROXY);
        synchronized(connections){checkCancelled();connections.add(connection);}
        try{
            connection.setConnectTimeout(6000);connection.setReadTimeout(6000);connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Connection","close");
            int code=connection.getResponseCode();
            boolean pass=key.equals("overseas")?code==204:code>=200&&code<400;
            return row(key,pass?"pass":"httpError",SystemClock.elapsedRealtime()-start).put("httpCode",code);
        }catch(javax.net.ssl.SSLException tls){return row(key,"tlsError",SystemClock.elapsedRealtime()-start);}
        catch(SocketTimeoutException timeout){return row(key,"timeout",SystemClock.elapsedRealtime()-start);}
        finally{connections.remove(connection);connection.disconnect();}
    }
    private JSONObject udpDns() throws Exception {
        checkCancelled();
        long start=SystemClock.elapsedRealtime();
        int id=new java.security.SecureRandom().nextInt(65536);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream wire=new DataOutputStream(bytes);
        wire.writeShort(id);wire.writeShort(0x0100);wire.writeShort(1);wire.writeShort(0);wire.writeShort(0);wire.writeShort(0);
        for(String label:"www.baidu.com".split("\\.")){byte[] part=label.getBytes(StandardCharsets.US_ASCII);wire.writeByte(part.length);wire.write(part);}
        wire.writeByte(0);wire.writeShort(1);wire.writeShort(1);
        DatagramSocket socket=new DatagramSocket();
        synchronized(sockets){if(cancelled){socket.close();throw new InterruptedException();}sockets.add(socket);}
        try{
            socket.connect(InetAddress.getByAddress(new byte[]{(byte)223,5,5,5}),53);socket.setSoTimeout(4000);
            byte[] query=bytes.toByteArray();socket.send(new DatagramPacket(query,query.length));
            DatagramPacket response=new DatagramPacket(new byte[4096],4096);socket.receive(response);
            byte[] data=response.getData();
            boolean valid=response.getLength()>=12 && ((data[0]&255)<<8 | (data[1]&255))==id
                && (data[2]&0x80)!=0 && (data[3]&15)==0 && ((data[6]&255)<<8 | (data[7]&255))>0;
            return row("udpDns",valid?"pass":"fail",SystemClock.elapsedRealtime()-start);
        }catch(SocketTimeoutException timeout){return row("udpDns","timeout",SystemClock.elapsedRealtime()-start);}
        finally{sockets.remove(socket);socket.close();}
    }
}
