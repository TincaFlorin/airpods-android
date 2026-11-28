# Keep hidden BluetoothSocket L2CAP methods accessible via reflection
-keepclassmembers class android.bluetooth.BluetoothDevice {
    public ** createInsecureL2capSocket(int);
    public ** createL2capSocket(int);
}
