package io.github.quan0505.daednext;

/** Pure text helpers. Parser columns count Unicode code points, Android uses UTF-16. */
final class InspectorText {
    static int position(String source,int line,int column){
        if(line<1||column<1)return -1;
        int start=0;
        for(int n=1;n<line;n++){int next=source.indexOf('\n',start);if(next<0)return -1;start=next+1;}
        int end=source.indexOf('\n',start);if(end<0)end=source.length();
        return source.offsetByCodePoints(start,Math.min(column-1,source.codePointCount(start,end)));
    }
    /** Bounded changed-block preview, not a patch to execute. */
    static String difference(String oldText,String newText){
        if(oldText.equals(newText))return "=\n";
        String[] a=oldText.split("\n",-1),b=newText.split("\n",-1);
        int prefix=0,suffix=0;
        while(prefix<a.length&&prefix<b.length&&a[prefix].equals(b[prefix]))prefix++;
        while(suffix<a.length-prefix&&suffix<b.length-prefix&&a[a.length-1-suffix].equals(b[b.length-1-suffix]))suffix++;
        StringBuilder out=new StringBuilder("@@ "+(prefix+1)+" @@\n");
        for(int i=prefix;i<a.length-suffix&&out.length()<8000;i++)out.append("− ").append(a[i]).append('\n');
        for(int i=prefix;i<b.length-suffix&&out.length()<8000;i++)out.append("+ ").append(b[i]).append('\n');
        return out.length()>8000?out.substring(0,8000)+"…":out.toString();
    }
}
