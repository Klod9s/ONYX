package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

/** Display labels are metadata; the stable recording filename never changes. */
final class SessionLabels {
    private SessionLabels(){}
    static String clean(String value){
        if(value==null)return "";
        String result=value.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]"," ").trim();
        return result.length()>80?result.substring(0,80):result;
    }
    static String get(Context context,String id){
        if(!SessionFileManager.isSafeSessionFilename(id))return "";
        try{return clean(context.getSharedPreferences("session_meta",Context.MODE_PRIVATE).getString(id+".label",""));}
        catch(ClassCastException e){return "";}
    }
    static boolean set(Context context,String id,String label){
        if(!SessionFileManager.isSafeSessionFilename(id)||!new File(context.getFilesDir(),id).isFile())return false;
        SharedPreferences.Editor edit=context.getSharedPreferences("session_meta",Context.MODE_PRIVATE).edit();
        String value=clean(label);
        return (value.isEmpty()?edit.remove(id+".label"):edit.putString(id+".label",value)).commit();
    }
}
