package cn.qiaomall.app;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override public void onCreate(android.os.Bundle savedInstanceState) {
        registerPlugin(StoreMap.class);
        registerPlugin(DeviceLocation.class);
        super.onCreate(savedInstanceState);
    }
}
