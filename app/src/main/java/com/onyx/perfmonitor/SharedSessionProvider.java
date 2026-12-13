package com.onyx.perfmonitor;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Versioned, read-only companion API. ONYX retains ownership of all session files. */
public final class SharedSessionProvider extends ContentProvider {
    static final String AUTHORITY="com.onyx.perfmonitor.sessions";
    static final String PERMISSION="com.onyx.perfmonitor.permission.READ_SESSIONS";
    static final String HYDRA="com.hydra.kernelmanager";
    private static final String[] COLUMNS={"session_id","modified_ms","size_bytes"};
    private static final String[] LABELED_COLUMNS={"session_id","modified_ms","size_bytes","display_name"};
    private static final int MAX_PAGE=100;

    @Override public boolean onCreate(){return true;}

    private void enforceCompanion(){
        Context context=getContext();
        if(context==null)throw new SecurityException("Session provider unavailable");
        int uid=Binder.getCallingUid();
        PackageManager pm=context.getPackageManager();
        String[] packages=pm.getPackagesForUid(uid);
        // UID is the security principal: do not admit a shared-UID package set.
        if(packages==null || packages.length!=1 || !HYDRA.equals(packages[0])
                || context.checkCallingPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED
                || pm.checkSignatures(uid,android.os.Process.myUid())!=PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("ONYX companion signature required");
        if(Build.VERSION.SDK_INT>=28){
            try{
                PackageInfo own=pm.getPackageInfo(context.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
                Signature[] signers=own.signingInfo==null?null:own.signingInfo.getApkContentsSigners();
                if(signers==null || signers.length==0)throw new SecurityException("Missing signing identity");
                for(Signature signer:signers)
                    if(!pm.hasSigningCertificate(uid,signer.toByteArray(),PackageManager.CERT_INPUT_RAW_X509))
                        throw new SecurityException("Companion signing certificate mismatch");
            }catch(PackageManager.NameNotFoundException e){throw new SecurityException("Signing identity unavailable",e);}
        }
    }

    private static List<String> route(Uri uri){
        if(uri==null || !"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())
                || uri.getFragment()!=null)throw new IllegalArgumentException("Invalid session URI");
        List<String> segments=uri.getPathSegments();
        if((segments.size()!=2 && segments.size()!=3) || !"v1".equals(segments.get(0))
                || !"sessions".equals(segments.get(1)))throw new IllegalArgumentException("Unknown session route");
        if(segments.size()==3 && (!SessionFileManager.isSafeSessionFilename(segments.get(2))
                || uri.getQuery()!=null))throw new IllegalArgumentException("Invalid session ID");
        return segments;
    }

    private File resolve(String id)throws IOException{
        if(!SessionFileManager.isSafeSessionFilename(id))throw new IOException("Invalid session ID");
        File root=getContext().getFilesDir().getCanonicalFile();
        File file=new File(root,id);
        if(!file.equals(file.getCanonicalFile()) || !file.isFile() || file.length()<=0)
            throw new IOException("Session unavailable");
        return file;
    }

    private static int pageArg(Uri uri,String name,int fallback,int max){
        List<String> values=uri.getQueryParameters(name);
        if(values.isEmpty())return fallback;
        if(values.size()!=1 || !values.get(0).matches("[0-9]{1,9}"))
            throw new IllegalArgumentException("Invalid paging argument");
        int n=Integer.parseInt(values.get(0));
        if(n<0 || n>max || ("limit".equals(name) && n==0))
            throw new IllegalArgumentException("Paging out of range");
        return n;
    }

    private static final class IndexRow {
        final String id;
        final long modified,size;
        IndexRow(File file){
            id=file.getName();modified=file.lastModified();size=file.length();
        }
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] selectionArgs,String sortOrder){
        enforceCompanion();
        List<String> segments=route(uri);
        if(segments.size()!=2 || selection!=null || selectionArgs!=null || sortOrder!=null
                || (projection!=null && !Arrays.equals(COLUMNS,projection) && !Arrays.equals(LABELED_COLUMNS,projection)))
            throw new IllegalArgumentException("Only fixed session index queries are supported");
        for(String key:uri.getQueryParameterNames())
            if(!"offset".equals(key) && !"limit".equals(key))throw new IllegalArgumentException("Unknown query argument");
        int offset=pageArg(uri,"offset",0,1000000),limit=pageArg(uri,"limit",MAX_PAGE,MAX_PAGE);
        boolean labeled=Arrays.equals(LABELED_COLUMNS,projection);
        MatrixCursor result=new MatrixCursor(labeled?LABELED_COLUMNS:COLUMNS,limit);
        File[] all=getContext().getFilesDir().listFiles((dir,name)->SessionFileManager.isSafeSessionFilename(name));
        if(all==null)throw new IllegalStateException("Session directory unavailable");
        List<IndexRow> visible=new ArrayList<>();
        for(File candidate:all){
            try{
                IndexRow row=new IndexRow(resolve(candidate.getName()));
                if(row.size>0&&row.modified>0)visible.add(row);
            }catch(IOException ignored){}
        }
        // Sort immutable observations, not filesystem properties that may change mid-sort.
        visible.sort(Comparator.comparingLong((IndexRow row)->row.modified).reversed().thenComparing(row->row.id));
        for(int i=offset;i<visible.size() && i-offset<limit;i++){
            IndexRow row=visible.get(i);
            if(labeled)result.addRow(new Object[]{row.id,row.modified,row.size,SessionLabels.get(getContext(),row.id)});
            else result.addRow(new Object[]{row.id,row.modified,row.size});
        }
        return result;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        enforceCompanion();
        List<String> segments=route(uri);
        if(segments.size()!=3 || !"r".equals(mode))throw new SecurityException("Read-only session files");
        // Do not follow a substituted symlink between path validation and open.
        java.io.FileDescriptor raw=null;
        try{
            File file=resolve(segments.get(2));
            raw=android.system.Os.open(file.getPath(),android.system.OsConstants.O_RDONLY
                    |android.system.OsConstants.O_NOFOLLOW|android.system.OsConstants.O_NONBLOCK
                    |android.system.OsConstants.O_CLOEXEC,0);
            android.system.StructStat stat=android.system.Os.fstat(raw);
            if(!android.system.OsConstants.S_ISREG(stat.st_mode)||stat.st_size<=0)
                throw new IOException("Not a regular session");
            return ParcelFileDescriptor.dup(raw);
        }catch(IOException|android.system.ErrnoException e){throw new FileNotFoundException("Session unavailable");}
        finally{
            if(raw!=null)try{android.system.Os.close(raw);}catch(android.system.ErrnoException ignored){}
        }
    }

    @Override public String getType(Uri uri){
        enforceCompanion();
        return route(uri).size()==2?"vnd.android.cursor.dir/vnd.onyx.session":"text/csv";
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new SecurityException("Read-only provider");}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new SecurityException("Read-only provider");}
    @Override public int delete(Uri uri,String selection,String[] args){throw new SecurityException("Read-only provider");}
    @Override public Bundle call(String method,String arg,Bundle extras){throw new SecurityException("Unsupported provider call");}
}
