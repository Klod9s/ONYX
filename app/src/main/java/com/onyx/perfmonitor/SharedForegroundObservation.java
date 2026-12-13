package com.onyx.perfmonitor;

final class SharedForegroundObservation {
    static final long MAX_AGE_MS=12000;
    final long generation,sequence,observedMs;
    final int displayId;
    final String pkg;
    final boolean valid;
    SharedForegroundObservation(long generation,long sequence,long observedMs,int displayId,
            String pkg,boolean valid,boolean interactive,boolean locked){
        this.generation=generation;this.sequence=sequence;this.observedMs=observedMs;
        this.displayId=displayId;this.pkg=pkg;
        this.valid=valid&&interactive&&!locked&&displayId==0&&pkg!=null&&pkg.length()<=255
                &&pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")&&!"com.android.systemui".equals(pkg);
    }
    boolean newerThan(SharedForegroundObservation previous,long now){
        return generation>0&&sequence>0&&observedMs>=0&&observedMs<=now
                &&(previous==null||(generation==previous.generation&&sequence>previous.sequence
                        &&observedMs>=previous.observedMs));
    }
    boolean fresh(long now){return valid&&now>=observedMs&&now-observedMs<=MAX_AGE_MS;}
    boolean usableFor(int scope,long now){return (scope==-1||scope==0)&&fresh(now);}
    boolean shouldNotify(SharedForegroundObservation previous,long now){
        return previous==null||previous.valid!=valid||!java.util.Objects.equals(previous.pkg,pkg)
                ||(valid&&!previous.fresh(now));
    }
}
