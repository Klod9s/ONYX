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

            prefs.edit().putString(AppUiStyle.PREF,AppUiStyle.ONYX).commit();
            ChartTimeline axis = new ChartTimeline(0,16000);
            View[] plots = {new FrameChartView(c,data,axis),
                new AnalysisContentBuilder.ChartView(c,axis,Collections.singletonList(values),t,AppColors.accent(c),false,null,false,1f,"%"),
                new AnalysisContentBuilder.ChartView(c,axis,Collections.nCopies(8,values),t,AppColors.accent(c),true,null,false,1f,"%")};
            for(View v:plots)v.layout(0,0,900,400);
            AnalysisContentBuilder builder=new AnalysisContentBuilder(c,null);
            android.media.ImageReader reader=android.media.ImageReader.newInstance(1024,1560,PixelFormat.RGBA_8888,3,
                android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
            HardwareRenderer renderer=new HardwareRenderer();
            renderer.setSurface(reader.getSurface());
            renderer.setLightSourceAlpha(.04f,.19f);
            renderer.setLightSourceGeometry(512,-100,1200,1400);
            RenderNode root=new RenderNode("root");
            root.setPosition(0,0,1024,1560);
            renderer.setContentRoot(root);
            float d=c.getResources().getDisplayMetrics().density;
            for(int mode:new int[]{3,0,1,2,3,2,1,0}){
                RecordingCanvas base=root.beginRecording();
                base.drawColor(Color.rgb(13,18,26));
                base.enableZ();
                RenderNode[] nodes=new RenderNode[3];
                for(int k=0;k<3;k++){
                    RenderNode card=new RenderNode("card");
                    card.setPosition(32,20+510*k,992,510+510*k);
                    Outline shape=new Outline();
                    shape.setRoundRect(0,0,960,490,Math.round(14*d));
                    card.setOutline(shape);
                    card.setElevation((mode&2)==0?0:Math.round(4*d));
                    android.graphics.drawable.GradientDrawable bg=builder.cardBackground();
                    if((mode&1)==0)bg.setColor(Color.rgb(22,32,48));
                    bg.setBounds(0,0,960,490);
                    RecordingCanvas rc=card.beginRecording();
                    bg.draw(rc);
                    nodes[k]=new RenderNode("plot");
                    nodes[k].setPosition(30,65,930,465);
                    rc.drawRenderNode(nodes[k]);
                    card.endRecording();
                    base.drawRenderNode(card);
                }
                base.disableZ();
                root.endRecording();
                long[] samples=new long[25];
                for(int i=-5;i<25;i++){
                    long begin=System.nanoTime();
                    axis.inspect(plots[0],(i+6)*500);
                    for(int k=0;k<3;k++){
                        plots[k].draw(nodes[k].beginRecording());
                        nodes[k].endRecording();
                    }
                    int result=renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
                    if((result&~1)!=0)throw new AssertionError(result);
                    try(android.media.Image image=reader.acquireLatestImage()){
                        if(image==null)throw new AssertionError("no image");
                    }
                    if(i>=0)samples[i]=System.nanoTime()-begin;
                }
                Arrays.sort(samples);
                android.util.Log.i("ChartProbe","effects="+mode+" medianUs="+samples[12]/1000+" p90Us="+samples[22]/1000);
            }
            renderer.destroy();
            reader.close();
        });
    }
}