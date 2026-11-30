# Keep hidden BluetoothSocket L2CAP methods accessible via reflection
-keepclassmembers class android.bluetooth.BluetoothDevice {
    public ** createInsecureL2capSocket(int);
    public ** createL2capSocket(int);
    public boolean isConnected();
}

# Strip verbose/debug logs from release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
