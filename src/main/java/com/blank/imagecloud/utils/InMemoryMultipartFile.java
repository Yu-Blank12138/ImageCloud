package com.blank.imagecloud.utils;

import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;

/**
 * 以字节数组承载的 MultipartFile 实现，供服务端抓取的外部图片复用现有上传链路。
 * 除读取内存中的字节外不产生额外临时文件，调用方负责控制字节数组大小。
 */
public class InMemoryMultipartFile implements MultipartFile {

    private final String name;
    private final String originalFilename;
    private final String contentType;
    private final byte[] content;

    /**
     * 用内存字节构造上传文件对象。
     *
     * @param name 表单字段名，单文件场景固定为 file
     * @param originalFilename 原始文件名，用于校验后缀与生成对象键
     * @param contentType 内容类型，可为空
     * @param content 文件字节，不能为空
     */
    public InMemoryMultipartFile(String name, String originalFilename, String contentType, byte[] content) {
        this.name = name;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.content = content == null ? new byte[0] : content;
    }

    /**
     * 返回表单字段名。
     *
     * @return 表单字段名
     */
    @Override
    public String getName() {
        return name;
    }

    /**
     * 返回原始文件名。
     *
     * @return 原始文件名，可能为空
     */
    @Override
    public String getOriginalFilename() {
        return originalFilename;
    }

    /**
     * 返回内容类型。
     *
     * @return 内容类型，未提供时为空
     */
    @Override
    public String getContentType() {
        return contentType;
    }

    /**
     * 判断当前文件是否没有内容。
     *
     * @return 字节数组为空时返回 true
     */
    @Override
    public boolean isEmpty() {
        return content.length == 0;
    }

    /**
     * 返回文件字节数。
     *
     * @return 文件大小，单位字节
     */
    @Override
    public long getSize() {
        return content.length;
    }

    /**
     * 返回文件字节副本，调用方修改不影响内部数据。
     *
     * @return 文件字节数组
     */
    @Override
    public byte[] getBytes() {
        return content.clone();
    }

    /**
     * 返回读取内存字节的输入流。
     *
     * @return 新的输入流实例
     */
    @Override
    public InputStream getInputStream() {
        return new ByteArrayInputStream(content);
    }

    /**
     * 将内存字节写入目标文件，供不支持直接读取字节的接口使用。
     *
     * @param dest 目标文件
     * @throws IOException 写入失败时抛出
     */
    @Override
    public void transferTo(File dest) throws IOException {
        try (OutputStream output = Files.newOutputStream(dest.toPath())) {
            output.write(content);
        }
    }
}
