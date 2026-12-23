package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

/** Display labels are metadata; the stable recording filename never changes. */
final class SessionLabels {
    private SessionLabels(){}
    private static final java.util.regex.Pattern BREAKS=java.util.regex.Pattern.compile("[\\p{Cntrl}\\p{Zl}\\p{Zp}]");
    static String clean(String value){
        if(value==null || value.isEmpty())return "";
        String result=BREAKS.matcher(value).replaceAll(" ").trim();
        return result.length()>80?result.substring(0,80):result;
    }
    static String get(Context context,String id){
        if(!SessionFileManager.isSafeSessionFilename(id))return "";
        try{return clean(context.getSharedPreferences("session_meta",Context.MODE_PRIVATE).getString(id+".label",""));}
        catch(ClassCastException e){return "";}
    }
    static boolean localOnly(Context context,String id){
        return context.getSharedPreferences("session_meta",Context.MODE_PRIVATE).getBoolean(id+".local",false);
    }
    static String exportName(Context context,String id){
        return SessionExportNames.csv(id,get(context,id),localOnly(context,id));
    }
    static boolean set(Context context,String id,String label,boolean localOnly){
        if(!SessionFileManager.isSafeSessionFilename(id)||!new File(context.getFilesDir(),id).isFile())return false;
        SharedPreferences.Editor edit=context.getSharedPreferences("session_meta",Context.MODE_PRIVATE).edit();
        String value=clean(label);
        if(value.isEmpty() || !localOnly)edit.remove(id+".local");
        else edit.putBoolean(id+".local",true);
        return (value.isEmpty()?edit.remove(id+".label"):edit.putString(id+".label",value)).commit();
    }
}
