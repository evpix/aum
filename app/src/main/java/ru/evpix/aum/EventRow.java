package ru.evpix.aum;

/** One row of the event history. */
public class EventRow {
    public static final int TYPE_INSTALLED = 0;
    public static final int TYPE_UPDATED = 1;
    public static final int TYPE_REMOVED = 2;

    public long id;
    public long ts;
    public String pkg;
    public String app;
    public int type;
    public String oldVer;
    public String newVer;
    public byte[] icon;
    /** raw installer package of the app ("installed from"), null if unknown */
    public String installer;
    /** timestamp refined from the usage data (Данные об использовании) */
    public boolean fromUsageData;
}
