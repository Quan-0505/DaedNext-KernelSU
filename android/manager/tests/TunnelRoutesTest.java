package io.github.quan0505.daednext;

public final class TunnelRoutesTest {
    private static final String LINK="[links]\n31: wg13home: <POINTOPOINT,NOARP,UP,LOWER_UP> mtu 1380 wireguard\n";
    private static void expect(String expected,String snapshot){
        String mode=new TunnelRoutes(snapshot).mode;
        if(!expected.equals(mode))throw new AssertionError(expected+" != "+mode);
    }
    public static void main(String[] args){
        expect("unknown","");
        expect("unknown","[links]\n[routes4]\n");
        expect("none","[links]\n1: lo: <UP> loopback\n");
        expect("inactive",LINK.replace(",UP,",","));
        expect("unknown",LINK+"[app4]\n1.1.1.1 dev wlan0\n");
        String split=LINK+"[routes4]\n10.99.0.0/24 dev wg13home table 51913\n[rules4]\n10540: from all to 10.99.0.0/24 lookup 51913\n[app4]\n1.1.1.1 via 192.168.5.1 dev wlan0\n";
        expect("split",split);
        expect("public",split.replace("1.1.1.1 via 192.168.5.1 dev wlan0","1.1.1.1 dev wg13home"));
        expect("policy",split.replace("10.99.0.0/24 dev","default dev"));
        expect("policy",split.replace("10.99.0.0/24 dev","0.0.0.0/1 dev"));
        expect("unknown",split.replace("lookup 51913","lookup 99"));
        expect("public",split+"[app6]\n2606:4700::1111 dev wg13home\n");
        expect("none",split.replace(" wireguard"," tun"));
        System.out.println("WG split/public/policy/inactive/unknown and stale routing-table cases passed");
    }
}
