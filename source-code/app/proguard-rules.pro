# Strip verbose debug logging in release builds.
-assumenosideeffects class android.util.Log {
    public static int d(...);
}
