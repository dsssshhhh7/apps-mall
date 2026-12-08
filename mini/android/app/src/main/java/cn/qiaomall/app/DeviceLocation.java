package cn.qiaomall.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.core.location.LocationManagerCompat;
import androidx.core.os.CancellationSignal;
import androidx.core.content.ContextCompat;
import com.getcapacitor.*;
import com.getcapacitor.annotation.*;
import java.util.*;

@CapacitorPlugin(name="DeviceLocation",permissions={@Permission(alias="location",strings={Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION}),@Permission(alias="approximate",strings={Manifest.permission.ACCESS_COARSE_LOCATION})})
public class DeviceLocation extends Plugin{
    @PluginMethod public void locate(PluginCall call){
        if(getPermissionState("approximate")!=PermissionState.GRANTED&&getPermissionState("location")!=PermissionState.GRANTED){requestPermissionForAlias("location",call,"permissionResult");return;}
        position(call);
    }
    @PermissionCallback private void permissionResult(PluginCall call){
        if(getPermissionState("location")==PermissionState.GRANTED||getPermissionState("approximate")==PermissionState.GRANTED)position(call);else call.reject("定位权限未开启");
    }
    private void send(PluginCall call,Location location){JSObject result=new JSObject();result.put("latitude",location.getLatitude());result.put("longitude",location.getLongitude());call.resolve(result);}
    @SuppressLint("MissingPermission") private void position(PluginCall call){
        LocationManager manager=(LocationManager)getContext().getSystemService(Context.LOCATION_SERVICE);
        List<String> providers=new ArrayList<>();
        if(getPermissionState("location")==PermissionState.GRANTED&&manager.isProviderEnabled(LocationManager.GPS_PROVIDER))providers.add(LocationManager.GPS_PROVIDER);
        if(manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER))providers.add(LocationManager.NETWORK_PROVIDER);
        if(providers.isEmpty()){call.reject("暂时无法获取手机定位");return;}
        Location best=null;
        for(String p:providers){
            Location cached=manager.getLastKnownLocation(p);
            if(cached!=null&&(SystemClock.elapsedRealtimeNanos()-cached.getElapsedRealtimeNanos())/1000000<300000&&(best==null||cached.getElapsedRealtimeNanos()>best.getElapsedRealtimeNanos()))best=cached;
        }
        if(best!=null){send(call,best);return;}
        getActivity().runOnUiThread(()->{
            Handler handler=new Handler(Looper.getMainLooper());var signals=new ArrayList<CancellationSignal>();
            var finished=new boolean[]{false};
            Runnable timeout=()->{if(!finished[0]){finished[0]=true;signals.forEach(CancellationSignal::cancel);call.reject("暂时无法获取手机定位");}};
            handler.postDelayed(timeout,12000);
            for(String p:providers){
                var signal=new CancellationSignal();signals.add(signal);
                LocationManagerCompat.getCurrentLocation(manager,p,signal,ContextCompat.getMainExecutor(getContext()),loc->{
                    if(finished[0]||loc==null)return;finished[0]=true;handler.removeCallbacks(timeout);signals.forEach(CancellationSignal::cancel);send(call,loc);
                });
            }
        });
    }
}
