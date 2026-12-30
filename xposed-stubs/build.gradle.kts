// Compile-only copies of the Xposed API signatures. The real classes come from LSPosed at runtime;
// nothing from this module is packed into the APK.
plugins { `java-library` }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
