package com.shuatidazi.app.model;

/**
 * 编码后的待识别图片载荷。
 */
public class EncodedImage {
    public final String mimeType;
    public final byte[] bytes;
    public final boolean blankImage;

    public EncodedImage(String mimeType, byte[] bytes) {
        this(mimeType, bytes, false);
    }

    public EncodedImage(String mimeType, byte[] bytes, boolean blankImage) {
        this.mimeType = mimeType;
        this.bytes = bytes;
        this.blankImage = blankImage;
    }
}
