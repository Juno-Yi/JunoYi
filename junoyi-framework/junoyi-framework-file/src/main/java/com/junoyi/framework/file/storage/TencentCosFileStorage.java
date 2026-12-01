package com.junoyi.framework.file.storage;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.junoyi.framework.file.domain.FileInfo;
import com.junoyi.framework.file.properties.FileStorageProperties;
import com.junoyi.framework.log.core.JunoYiLog;
import com.junoyi.framework.log.core.JunoYiLogFactory;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.region.Region;
import jakarta.annotation.PreDestroy;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Date;

/**
 * 腾讯云 COS 文件存储实现
 * @author Fan
 * */
public class TencentCosFileStorage implements FileStorage {

    private static final JunoYiLog log = JunoYiLogFactory.getLogger(TencentCosFileStorage.class);

    private final FileStorageProperties.TencentCosConfig config;
    private final COSClient cosClient;

    public TencentCosFileStorage(FileStorageProperties properties) {
        this.config = properties.getTencentCos();
        validateConfig();
        COSCredentials credentials = new BasicCOSCredentials(config.getSecretId(), config.getSecretKey());
        ClientConfig clientConfig = new ClientConfig(new Region(config.getRegion()));
        clientConfig.setHttpProtocol(HttpProtocol.https);
        this.cosClient = new COSClient(credentials, clientConfig);
    }

    private void validateConfig() {
        if (config == null || StrUtil.isBlank(config.getSecretId()) || StrUtil.isBlank(config.getSecretKey())
                || StrUtil.isBlank(config.getRegion()) || StrUtil.isBlank(config.getBucketName())) {
            throw new IllegalArgumentException("腾讯云COS配置不完整，请设置 junoyi.file.tencent-cos 的 "
                    + "secret-id、secret-key、region 和 bucket-name");
        }
    }

    @PreDestroy
    public void shutdown() {
        cosClient.shutdown();
    }

    @Override
    public FileInfo upload(MultipartFile file, String path) {
        try (InputStream inputStream = file.getInputStream()) {
            return uploadKnownSize(inputStream, file.getOriginalFilename(), path,
                    file.getContentType(), file.getSize());
        } catch (IOException e) {
            throw new IllegalStateException("读取上传文件失败", e);
        }
    }

    @Override
    public FileInfo upload(InputStream inputStream, String fileName, String path, String contentType) {
        // COS 的流式上传需要准确的 Content-Length；未知长度时先落临时文件。
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("junoyi-cos-", ".upload");
            Files.copy(inputStream, tempFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            try (InputStream copiedStream = Files.newInputStream(tempFile)) {
                return uploadKnownSize(copiedStream, fileName, path, contentType, Files.size(tempFile));
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取上传文件流失败", e);
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException e) {
                    log.warn("File Manager", "Failed to delete COS upload temporary file", e);
                }
            }
        }
    }

    private FileInfo uploadKnownSize(InputStream inputStream, String fileName, String path,
                                     String contentType, long fileSize) {
        String extension = FileUtil.extName(fileName);
        String storageName = IdUtil.simpleUUID() + (StrUtil.isBlank(extension) ? "" : "." + extension);
        String filePath = buildFullPath(path, storageName);

        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(fileSize);
        if (StrUtil.isNotBlank(contentType)) {
            metadata.setContentType(contentType);
        }
        cosClient.putObject(new PutObjectRequest(config.getBucketName(), filePath, inputStream, metadata));

        return FileInfo.builder()
                .originalName(fileName)
                .storageName(storageName)
                .filePath(filePath)
                .fileUrl(getFileUrl(filePath))
                .fileSize(fileSize)
                .contentType(contentType)
                .extension(extension)
                .storageType("tencent-cos")
                .uploadTime(LocalDateTime.now())
                .build();
    }

    @Override
    public byte[] download(String filePath) {
        COSObject object = cosClient.getObject(config.getBucketName(), filePath);
        try (InputStream inputStream = object.getObjectContent();
             ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            inputStream.transferTo(outputStream);
            return outputStream.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("腾讯云COS文件下载失败: " + filePath, e);
        }
    }

    @Override
    public boolean delete(String filePath) {
        try {
            cosClient.deleteObject(config.getBucketName(), filePath);
            return true;
        } catch (Exception e) {
            log.error("File Manager", "COS文件删除失败: {}", filePath, e);
            return false;
        }
    }

    @Override
    public boolean exists(String filePath) {
        try {
            return cosClient.doesObjectExist(config.getBucketName(), filePath);
        } catch (Exception e) {
            log.error("File Manager", "COS文件检查失败: {}", filePath, e);
            return false;
        }
    }

    @Override
    public String getFileUrl(String filePath) {
        if (StrUtil.isNotBlank(config.getCustomDomain())) {
            return StrUtil.removeSuffix(config.getCustomDomain().trim(), "/") + "/" + filePath;
        }
        return "https://" + config.getBucketName() + ".cos." + config.getRegion()
                + ".myqcloud.com/" + filePath;
    }

    @Override
    public String getFileUrl(String filePath, long expireSeconds) {
        if (expireSeconds <= 0 || expireSeconds > (Long.MAX_VALUE - System.currentTimeMillis()) / 1000) {
            throw new IllegalArgumentException("URL有效期必须为正数且不能溢出");
        }
        Date expiration = new Date(System.currentTimeMillis() + expireSeconds * 1000);
        return cosClient.generatePresignedUrl(config.getBucketName(), filePath, expiration).toString();
    }

    private String buildFullPath(String path, String fileName) {
        LocalDateTime now = LocalDateTime.now();
        String datePath = String.format("%d/%02d/%02d",
                now.getYear(), now.getMonthValue(), now.getDayOfMonth());
        return (StrUtil.isBlank(path) ? "other" : path) + "/" + datePath + "/" + fileName;
    }
}
