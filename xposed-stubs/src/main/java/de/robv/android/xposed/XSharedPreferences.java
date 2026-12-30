package de.robv.android.xposed;

import java.util.Set;

public final class XSharedPreferences {
    public XSharedPreferences(String packageName, String prefFileName) {}

    public boolean reload() { return false; }

    public boolean hasFileChanged() { return false; }

    public java.io.File getFile() { return null; }

    public boolean getBoolean(String key, boolean defValue) { return defValue; }

    public Set<String> getStringSet(String key, Set<String> defValues) { return defValues; }
}
