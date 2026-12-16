package cn.qiaomall.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@CapacitorPlugin(name = "StoreMap")
public class StoreMap extends Plugin {
    private static final String AMAP = "com.autonavi.minimap";
    private static final String BAIDU = "com.baidu.BaiduMap";
    private static final String GOOGLE = "com.google.android.apps.maps";

    private record Target(String label, Drawable icon, Intent intent) {}

    private static Uri route(
            String provider, String name, double latitude, double longitude, String gps) {
        return switch (provider) {
            case AMAP -> Uri.parse("amapuri://route/plan/").buildUpon()
                    .appendQueryParameter("sourceApplication", "旭恒鸿域商城")
                    .appendQueryParameter("dlat", Double.toString(latitude))
                    .appendQueryParameter("dlon", Double.toString(longitude))
                    .appendQueryParameter("dname", name)
                    .appendQueryParameter("dev", "0")
                    .appendQueryParameter("t", "0")
                    .build();
            case BAIDU -> Uri.parse("baidumap://map/direction").buildUpon()
                    .appendQueryParameter("origin", "我的位置")
                    .appendQueryParameter("destination",
                            "name:" + name.replace('|', '｜') + "|latlng:" + latitude + "," + longitude)
                    .appendQueryParameter("mode", "driving")
                    .appendQueryParameter("coord_type", "gcj02")
                    .appendQueryParameter("src", "andr.qiaomall.app")
                    .build();
            case GOOGLE -> Uri.parse("https://www.google.com/maps/dir/").buildUpon()
                    .appendQueryParameter("api", "1")
                    .appendQueryParameter("destination", gps)
                    .appendQueryParameter("travelmode", "driving")
                    .build();
            default -> Uri.parse("google.navigation:q=" + gps + "&mode=d");
        };
    }

    private void complete(PluginCall call, String status) {
        var result = new JSObject();
        result.put("status", status);
        call.resolve(result);
    }

    private void launch(PluginCall call, Target target) {
        try {
            getActivity().startActivity(target.intent());
            complete(call, "opened");
        } catch (ActivityNotFoundException | SecurityException e) {
            complete(call, "unavailable");
        }
    }

    @PluginMethod
    public void open(PluginCall call) {
        String name = call.getString("name", "");
        Double lat = call.getDouble("latitude");
        Double lng = call.getDouble("longitude");
        Double wgsLat = call.getDouble("wgsLatitude");
        Double wgsLng = call.getDouble("wgsLongitude");
        if (lat == null || lng == null || wgsLat == null || wgsLng == null
                || !(Math.abs(lat) <= 90 && Math.abs(lng) <= 180
                && Math.abs(wgsLat) <= 90 && Math.abs(wgsLng) <= 180)) {
            call.reject("门店坐标无效");
            return;
        }

        Activity activity = getActivity();
        PackageManager packages = activity.getPackageManager();
        String gps = wgsLat + "," + wgsLng;
        Map<String, Target> found = new LinkedHashMap<>();
        for (String provider : new String[] {AMAP, BAIDU, GOOGLE}) {
            Intent intent = new Intent(Intent.ACTION_VIEW, route(provider, name, lat, lng, gps))
                    .setPackage(provider);
            ResolveInfo info = packages.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (info != null) {
                String label = switch (provider) {
                    case AMAP -> "高德地图";
                    case BAIDU -> "百度地图";
                    default -> "Google 地图";
                };
                found.put(provider, new Target(label, info.loadIcon(packages), intent));
            }
        }
        Intent standard = new Intent(Intent.ACTION_VIEW, route("", name, lat, lng, gps));
        for (ResolveInfo info : packages.queryIntentActivities(standard, PackageManager.MATCH_DEFAULT_ONLY)) {
            String provider = info.activityInfo.packageName;
            if (!provider.equals("com.tencent.map") && !found.containsKey(provider)) {
                found.put(provider, new Target(info.loadLabel(packages).toString(),
                        info.loadIcon(packages), new Intent(standard).setPackage(provider)));
            }
        }

        var choices = new ArrayList<>(found.values());
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                complete(call, "cancelled");
            } else if (choices.isEmpty()) {
                complete(call, "none");
            } else if (choices.size() == 1) {
                launch(call, choices.get(0));
            } else {
                int size = Math.round(28 * activity.getResources().getDisplayMetrics().density);
                var adapter = new ArrayAdapter<Target>(activity, android.R.layout.select_dialog_item, choices) {
                    @Override
                    public View getView(int index, View previous, ViewGroup parent) {
                        TextView row = (TextView) super.getView(index, previous, parent);
                        Target option = choices.get(index);
                        row.setText(option.label());
                        Drawable icon = option.icon();
                        icon.setBounds(0, 0, size, size);
                        row.setCompoundDrawablePadding(size / 2);
                        row.setCompoundDrawablesRelative(icon, null, null, null);
                        return row;
                    }
                };
                new AlertDialog.Builder(activity)
                        .setTitle("选择导航软件")
                        .setAdapter(adapter, (dialog, index) -> launch(call, choices.get(index)))
                        .setNegativeButton("取消", (dialog, which) -> complete(call, "cancelled"))
                        .setOnCancelListener(dialog -> complete(call, "cancelled"))
                        .show();
            }
        });
    }
}
