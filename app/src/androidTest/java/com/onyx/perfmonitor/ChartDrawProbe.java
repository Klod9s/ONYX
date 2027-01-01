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

            Bitmap[] bm={Bitmap.createBitmap(900,400,Bitmap.Config.ARGB_8888), Bitmap.createBitmap(900,400,Bitmap.Config.ARGB_8888)};
            Canvas[] canvas={new Canvas(bm[0]),new Canvas(bm[1])};
            for(String style:new String[]{AppUiStyle.ONYX,AppUiStyle.MATERIAL,AppUiStyle.MINIMAL}){
                prefs.edit().putString(AppUiStyle.PREF,style).commit();
                ChartTimeline axis=new ChartTimeline(0,16000);
                View[][] plots=new View[2][2];
                for(int k=0;k<2;k++){
                    List<List<Double>> series=Collections.nCopies(k==0?1:8,values);
                    plots[0][k]=new OldBuilder.ChartView(c,axis,series,t,AppColors.accent(c),false,null,false,1f,"%");
                    plots[1][k]=new AnalysisContentBuilder.ChartView(c,axis,series,t,AppColors.accent(c),false,null,false,1f,"%");
                    for(int j=0;j<2;j++){
                        plots[j][k].layout(0,0,900,400);
                        ((ChartGestures.Plot)plots[j][k]).navigation(true);
                    }
                }
                long[][] times=new long[2][60];
                for(int i=-20;i<60;i++){
                    axis.window.begin();
                    axis.window.scale(.965,.43);
                    axis.moved();
                    if(i%10==0)axis.settle();
                    if(i==58)axis.window.reset();
                    if(i==59)axis.settle();
                    for(int k=0;k<2;k++){
                        for(int m=0;m<2;m++){
                            int j=(i+m)&1;
                            bm[j].eraseColor(0);
                            long start=System.nanoTime();
                            plots[j][k].draw(canvas[j]);
                            if(i>=0)times[j][i]+=System.nanoTime()-start;
                        }
                        if(!bm[0].sameAs(bm[1]))throw new AssertionError(style+" "+i+" "+k);
                    }
                }
                for(int j=0;j<2;j++){
                    Arrays.sort(times[j]);
                    android.util.Log.i("ChartProbe",style+" new="+j+" medianUs="+times[j][30]/1000+" p90Us="+times[j][53]/1000);
                }
            }
        });
    }
}