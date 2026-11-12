package com.fontkit;

import android.os.Parcel;
import android.os.Parcelable;

/** Font directory entry. Declared as parcelable in IFontService.aidl. */
public class FontEntry implements Parcelable {

    public final String name;
    public final boolean hasBold;

    public FontEntry(String name, boolean hasBold) {
        this.name = name;
        this.hasBold = hasBold;
    }

    protected FontEntry(Parcel in) {
        name = in.readString();
        hasBold = in.readByte() != 0;
    }

    @Override public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(name);
        dest.writeByte((byte) (hasBold ? 1 : 0));
    }

    @Override public int describeContents() { return 0; }

    public static final Creator<FontEntry> CREATOR = new Creator<FontEntry>() {
        @Override public FontEntry createFromParcel(Parcel in) { return new FontEntry(in); }
        @Override public FontEntry[] newArray(int size) { return new FontEntry[size]; }
    };
}
