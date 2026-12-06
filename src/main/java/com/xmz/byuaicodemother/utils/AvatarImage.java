package com.xmz.byuaicodemother.utils;

import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;

public record AvatarImage(byte[] bytes, String extension, String contentType) {

    private static final long MAX_BYTES = 2L * 1024 * 1024;
    private static final int MAX_DIMENSION = 4096;

    public static AvatarImage read(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请选择不超过 2 MB 的头像图片");
        }
        try {
            byte[] content = file.getBytes();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw unsupportedImage();
                var reader = readers.next();
                try {
                    String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                    if (!format.equals("png") && !format.equals("jpeg")) throw unsupportedImage();
                    reader.setInput(input, true, true);
                    int dimension = Math.max(reader.getWidth(0), reader.getHeight(0));
                    if (dimension > MAX_DIMENSION) {
                        throw new BusinessException(ErrorCode.PARAMS_ERROR, "头像宽高均须不超过 4096 像素");
                    }
                    // 解码确认内容有效，上传原始图片保留拍摄方向和透明度。
                    var sample = reader.getDefaultReadParam();
                    int step = Math.max(1, dimension / 512);
                    sample.setSourceSubsampling(step, step, 0, 0);
                    reader.read(0, sample).flush();
                    return new AvatarImage(content, format.equals("jpeg") ? "jpg" : "png", "image/" + format);
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | IllegalArgumentException error) {
            throw unsupportedImage();
        }
    }

    private static BusinessException unsupportedImage() {
        return new BusinessException(ErrorCode.PARAMS_ERROR, "头像须为可读取的 JPG 或 PNG 图片");
    }
}
