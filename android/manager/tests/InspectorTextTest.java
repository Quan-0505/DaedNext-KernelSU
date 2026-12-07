package io.github.quan0505.daednext;
public final class InspectorTextTest {
    public static void main(String[] args){
        String s="a\n😀中x\n";
        if(InspectorText.position(s,2,3)!=5)throw new AssertionError("Unicode column");
        if(InspectorText.position(s,2,99)!=6)throw new AssertionError("Column clamp");
        if(InspectorText.position(s,8,1)!=-1)throw new AssertionError("Outside edited section");
        if(!InspectorText.difference("a\nb\nc","a\nx\nc").equals("@@ 2 @@\n− b\n+ x\n"))throw new AssertionError("Changed-block preview");
        if(!InspectorText.difference("a","a").equals("=\n"))throw new AssertionError("Identical revision");
        System.out.println("Inspector Unicode positions and bounded revision difference passed");
    }
}
