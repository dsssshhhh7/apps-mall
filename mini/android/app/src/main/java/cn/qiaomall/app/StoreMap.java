package cn.qiaomall.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name="StoreMap")
public class StoreMap extends Plugin {
    @PluginMethod public void open(PluginCall call) {
        double lat=call.getDouble("latitude",0.0), lon=call.getDouble("longitude",0.0);
        String point=lat+","+lon;
        Uri uri=Uri.parse("geo:"+point+"?q="+Uri.encode(point+"("+call.getString("name","")+")"));
        JSObject result=new JSObject();
        try {
            getActivity().startActivity(new Intent(Intent.ACTION_VIEW,uri));
            result.put("opened", true);
        } catch (ActivityNotFoundException e) {
            result.put("opened", false);
        }
        call.resolve(result);
    }
}
