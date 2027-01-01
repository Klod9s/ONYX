package com.onyx.perfmonitor;
import android.content.*;
import android.graphics.*;
import android.view.*;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.util.*;

public class ChartDrawProbe {
    @Test public void measure() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            SharedPreferences prefs = c.getSharedPreferences("app_settings", 0);
            SessionData.DoubleList f = new SessionData.DoubleList(), t = new SessionData.DoubleList(), values = new SessionData.DoubleList();
            for (int i=0;i<1000000;i++) f.addDouble(i%200==0?64:16);
            for (int i=0;i<32000;i++){t.addDouble(i*.5);values.addDouble(60+Math.sin(i*.01)*5);}
            FrameChartData data = new FrameChartData(f,Collections.emptySet());
            Bitmap bm = Bitmap.createBitmap(900,400,Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bm);
            for (String style:new String[]{AppUiStyle.ONYX,AppUiStyle.MATERIAL,AppUiStyle.MINIMAL,AppUiStyle.ONYX}) {
                prefs.edit().putString(AppUiStyle.PREF,style).apply();
                ChartTimeline timeline = new ChartTimeline(0,16000);
                View[] plots = {new FrameChartView(c,data,timeline),
                    new AnalysisContentBuilder.ChartView(c,timeline,Collections.singletonList(values),t,AppColors.accent(c),false,null,false,1f,"%"),
                    new AnalysisContentBuilder.ChartView(c,timeline,Collections.nCopies(8,values),t,AppColors.accent(c),true,null,false,1f,"%")};
                for(View v:plots){v.layout(0,0,900,400);v.draw(canvas);}
                for(int mode=0;mode<2;mode++){
                    for(View v:plots)((ChartGestures.Plot)v).navigation(mode==1);
                    long[] samples=new long[30];
                    for(int i=-10;i<30;i++){
                        long begin=System.nanoTime();
                        if(mode==0){
                            MotionEvent e=MotionEvent.obtain(0,10,i==-10?0:2,120+(i+10)*16,180,0);
                            plots[0].onTouchEvent(e);e.recycle();
                        }else{
                            timeline.window.begin();
                            timeline.window.scale(.98,.45);
                            timeline.moved();
                        }
                        for(View v:plots)v.draw(canvas);
                        if(i>=0)samples[i]=System.nanoTime()-begin;
                    }
                    Arrays.sort(samples);
                    android.util.Log.i("ChartProbe",style+" mode="+mode+" medianUs="+samples[15]/1000+" p90Us="+samples[26]/1000);
                }
            }
            bm.recycle();
        });
    }
}