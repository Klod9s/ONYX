package com.onyx.perfmonitor;

final class SharedForegroundObservation {
    private static final java.util.regex.Pattern PACKAGE =
            java.util.regex.Pattern.compile("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+");
    static final long MAX_AGE_MS=12000;
    static final long TRANSITION_GRACE_MS=150;
    final long generation,sequence,observedMs;
    final int displayId;
    final String pkg;
    final boolean valid,transientUnknown;
    SharedForegroundObservation(long generation,long sequence,long observedMs,int displayId,
            String pkg,boolean valid,boolean interactive,boolean locked){
        this.generation=generation;this.sequence=sequence;this.observedMs=observedMs;
        this.displayId=displayId;this.pkg=pkg;
        // Only an explicitly classified event race may defer fallback; legacy -1 is hard invalid.
        this.transientUnknown=!valid&&interactive&&!locked&&displayId==-2&&"".equals(pkg);
        this.valid=valid&&interactive&&!locked&&displayId==0&&pkg!=null&&pkg.length()<=255
                &&PACKAGE.matcher(pkg).matches()&&!"com.android.systemui".equals(pkg);
    }
    boolean newerThan(SharedForegroundObservation previous,long now){
        return generation>0&&sequence>0&&observedMs>=0&&observedMs<=now
                &&(previous==null||(generation==previous.generation&&sequence>previous.sequence
                        &&observedMs>=previous.observedMs));
    }
    boolean fresh(long now){return valid&&now>=observedMs&&now-observedMs<=MAX_AGE_MS;}
    boolean usableFor(int scope,long now){return (scope==-1||scope==0)&&fresh(now);}
    // An ambiguous, unlocked transition may defer detector reactivation, but
    // never becomes a usable foreground package. Repeated unknowns cannot extend it.
    long transitionDeadline(SharedForegroundObservation previous,long existing,long now){
        if(!transientUnknown)return 0;
        if(existing!=0)return existing;
        return previous!=null&&previous.fresh(now)?now+TRANSITION_GRACE_MS:0;
    }
    boolean shouldNotify(SharedForegroundObservation previous,long now){
        return previous==null||previous.valid!=valid||!java.util.Objects.equals(previous.pkg,pkg)
                ||(valid&&!previous.fresh(now));
    }
}
