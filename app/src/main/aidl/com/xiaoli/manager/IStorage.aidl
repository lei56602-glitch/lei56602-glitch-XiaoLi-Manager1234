package com.xiaoli.manager;
import android.os.ParcelFileDescriptor;
interface IStorage {
    void destroy() = 16777114;
    String[] entries(String path) = 1;
    ParcelFileDescriptor read(String path) = 2;
}
