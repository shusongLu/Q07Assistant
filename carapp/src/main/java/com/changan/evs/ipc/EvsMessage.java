package com.changan.evs.ipc;

import android.os.Parcel;
import android.os.Parcelable;
import android.view.Surface;

import java.util.ArrayList;
import java.util.List;

/**
 * 与全景影像 com.changan.evs.ipc.EvsMessage 具有相同 Parcel 字段顺序。
 * 只实现当前预览需要的 int / Surface 数据，但完整保留协议里的其它数组字段。
 */
public class EvsMessage implements Parcelable {

    private int messageId;
    private long timeStamp;
    private int requestId;
    private int code;
    private List<Surface> surfaceList = new ArrayList<>();
    private List<Integer> intList = new ArrayList<>();
    private List<Long> longList = new ArrayList<>();
    private List<Byte> byteList = new ArrayList<>();
    private List<Double> doubleList = new ArrayList<>();
    private List<String> stringList = new ArrayList<>();

    public EvsMessage() {
    }

    public EvsMessage(int messageId) {
        this.messageId = messageId;
    }

    public int getMessageId() {
        return messageId;
    }

    public void setMessageId(int messageId) {
        this.messageId = messageId;
    }

    public long getTimeStamp() {
        return timeStamp;
    }

    public void setTimeStamp(Long timeStamp) {
        this.timeStamp = timeStamp == null ? 0L : timeStamp;
    }

    public int getRequestId() {
        return requestId;
    }

    public void setRequestId(int requestId) {
        this.requestId = requestId;
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public EvsMessage addData(int value) {
        intList.add(value);
        return this;
    }

    public EvsMessage addData(byte value) {
        byteList.add(value);
        return this;
    }

    public EvsMessage addData(Surface surface) {
        surfaceList.add(surface);
        return this;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(messageId);
        out.writeLong(timeStamp);
        out.writeInt(requestId);
        out.writeInt(code);
        out.writeTypedList(surfaceList);
        out.writeIntArray(toIntArray(intList));
        out.writeLongArray(toLongArray(longList));
        out.writeByteArray(toByteArray(byteList));
        out.writeDoubleArray(toDoubleArray(doubleList));
        out.writeStringList(stringList);
    }

    public void readFromParcel(Parcel in) {
        messageId = in.readInt();
        timeStamp = in.readLong();
        requestId = in.readInt();
        code = in.readInt();
        surfaceList = in.createTypedArrayList(Surface.CREATOR);
        if (surfaceList == null) surfaceList = new ArrayList<>();
        intList = toList(in.createIntArray());
        longList = toLongList(in.createLongArray());
        byteList = toByteList(in.createByteArray());
        doubleList = toDoubleList(in.createDoubleArray());
        stringList = in.createStringArrayList();
        if (stringList == null) stringList = new ArrayList<>();
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static long[] toLongArray(List<Long> list) {
        long[] out = new long[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static byte[] toByteArray(List<Byte> list) {
        byte[] out = new byte[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static double[] toDoubleArray(List<Double> list) {
        double[] out = new double[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static List<Integer> toList(int[] arr) {
        List<Integer> out = new ArrayList<>();
        if (arr != null) for (int v : arr) out.add(v);
        return out;
    }

    private static List<Long> toLongList(long[] arr) {
        List<Long> out = new ArrayList<>();
        if (arr != null) for (long v : arr) out.add(v);
        return out;
    }

    private static List<Byte> toByteList(byte[] arr) {
        List<Byte> out = new ArrayList<>();
        if (arr != null) for (byte v : arr) out.add(v);
        return out;
    }

    private static List<Double> toDoubleList(double[] arr) {
        List<Double> out = new ArrayList<>();
        if (arr != null) for (double v : arr) out.add(v);
        return out;
    }

    protected EvsMessage(Parcel in) {
        readFromParcel(in);
    }

    public static final Creator<EvsMessage> CREATOR = new Creator<EvsMessage>() {
        @Override
        public EvsMessage createFromParcel(Parcel in) {
            return new EvsMessage(in);
        }

        @Override
        public EvsMessage[] newArray(int size) {
            return new EvsMessage[size];
        }
    };
}
