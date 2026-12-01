# 腾讯云 COS 文件存储使用说明

本项目通过 `junoyi-framework-file` 的 `FileStorage` 接口接入腾讯云 COS。启用后，现有的 `/upload/{bizType}` 接口和 `FileHelper` 调用方式保持不变；新上传的文件写入 COS。

## 1. 准备存储桶和权限

在腾讯云 COS 控制台创建存储桶，记录以下信息：

| 配置 | 说明 | 示例 |
| --- | --- | --- |
| `secret-id`、`secret-key` | 有目标存储桶权限的密钥，建议使用子账号 | 从访问管理控制台获取 |
| `region` | 存储桶地域简称 | `ap-guangzhou` |
| `bucket-name` | 完整名称，**包含 AppId** | `example-1250000000` |
| `custom-domain` | 可选，已经绑定到存储桶的 HTTPS 访问域名 | `https://static.example.com` |

根据实际调用给子账号授予目标存储桶的最小权限：上传需要 `cos:PutObject`，下载和签名下载需要 `cos:GetObject`，存在性检查需要 `cos:HeadObject`，删除需要 `cos:DeleteObject`。权限范围应限制到使用的存储桶和对象路径。不要将密钥提交到代码仓库。

## 2. 配置并启动

在 `junoyi-server/src/main/resources/application.yml` 的 `junoyi.file` 下，将 `storage-type` 改为 `tencent-cos`。当前配置通过环境变量读取密钥、地域和桶名：

```yaml
junoyi:
  file:
    storage-type: tencent-cos
    tencent-cos:
      secret-id: ${TENCENT_COS_SECRET_ID:}
      secret-key: ${TENCENT_COS_SECRET_KEY:}
      region: ${TENCENT_COS_REGION:ap-guangzhou}
      bucket-name: ${TENCENT_COS_BUCKET_NAME:your-bucket-1250000000}
      # custom-domain: https://static.example.com
```

启动前在运行环境设置真实值。例如本地终端：

```bash
export TENCENT_COS_SECRET_ID='实际 SecretId'
export TENCENT_COS_SECRET_KEY='实际 SecretKey'
export TENCENT_COS_REGION='ap-guangzhou'
export TENCENT_COS_BUCKET_NAME='实际桶名-1250000000'
```

如果通过 IDE 启动，需要在该启动配置的环境变量中设置相同的值。只配置终端环境变量不会自动传给已经打开的 IDE 进程。服务启动时会检查四项配置是否为空；当前实现不会在启动时连接 COS，凭据与权限是否正确需通过实际上传验证。

## 3. 上传文件

前端原有文件上传功能无需改接口。接口为 `POST /upload/{bizType}`，表单字段名为 `file`；`bizType` 使用现有业务类型，例如 `image`、`document`、`avatar`。测试时带上登录后的访问令牌：

```bash
curl -X POST 'http://localhost:7588/upload/image' \
  -H 'Authorization: Bearer <访问令牌>' \
  -F 'file=@./example.png'
```

成功响应中的 `filePath` 是 COS 对象 Key，例如 `image/2026/12/01/<随机文件名>.png`；`storageType` 为 `tencent-cos`；`fileUrl` 为公开访问地址。业务表建议保存 `filePath` 或响应中实际需要的文件信息，不要从 URL 反推对象 Key。

Java 代码继续使用 `FileHelper`：

```java
FileInfo fileInfo = fileHelper.upload(file, "image");
byte[] bytes = fileHelper.download(fileInfo.getFilePath());
String temporaryUrl = fileHelper.getFileUrl(fileInfo.getFilePath(), 600);
boolean exists = fileHelper.exists(fileInfo.getFilePath());
boolean deleted = fileHelper.delete(fileInfo.getFilePath());
```

流式上传 `fileHelper.upload(inputStream, fileName, path, contentType)` 也可使用。因为 COS 上传需要准确的文件长度，该方法会先写入系统临时目录，上传后删除临时文件；部署时应给临时目录留出足够空间。

## 4. 公开访问与私有访问

`getFileUrl(filePath)` 和上传响应里的 `fileUrl` 是不带签名的地址，适用于允许公开读取的存储桶或可公开访问的自定义域名。私有存储桶应通过 `getFileUrl(filePath, expireSeconds)` 生成临时签名地址，不能把不带签名的 `fileUrl` 当作可访问链接。临时签名地址到期后需重新生成。

如果官网要在浏览器直接预览 COS 文件，建议给存储桶绑定自定义域名并配置 `custom-domain`。腾讯云说明：2024 年起新建存储桶的默认域名不支持浏览器直接预览对象。[腾讯云域名合规说明](https://cloud.tencent.com/document/faq/436/102489)

切换 `storage-type` 只影响之后的文件操作。以前上传到本地或阿里云 OSS 的文件不会自动迁移，原有文件记录也不会自动转换成 COS 路径；迁移旧文件需要单独处理。

## 5. 常见报错

| 现象 | 检查项 |
| --- | --- |
| 启动提示“腾讯云COS配置不完整” | 检查环境变量是否传入当前服务进程，以及 `storage-type` 是否为 `tencent-cos`。 |
| 上传返回 403 或 `AccessDenied` | 检查密钥对应子账号是否有目标桶及路径的 `PutObject` 权限。 |
| 提示桶不存在或地域错误 | `bucket-name` 必须包含 AppId，`region` 必须与存储桶所在地域一致。 |
| 上传成功但 `fileUrl` 打不开 | 检查桶是否私有；私有桶使用临时签名 URL。浏览器预览还需检查自定义域名配置。 |
| 存在性检查返回 `false` | 除对象不存在外，也可能是 `HeadObject` 权限或网络问题；同时查看服务日志。 |
| 流式上传时临时目录空间不足 | 增加临时磁盘空间，或改用已知长度的 `MultipartFile` 上传。 |

腾讯云 Java SDK 的坐标和基本用法见 [官方 SDK 仓库](https://github.com/tencentyun/cos-java-sdk-v5)。
