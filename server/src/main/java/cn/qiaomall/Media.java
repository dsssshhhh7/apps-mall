package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
class Media implements WebMvcConfigurer {
  final Path dir;

  Media(@Value("${mall.upload-dir}") String path) {
    this.dir = Path.of(path).toAbsolutePath().normalize();
  }

  public void addResourceHandlers(ResourceHandlerRegistry registry) {
    registry
        .addResourceHandler("/media/uploads/**")
        .addResourceLocations(dir.toUri().toString().replaceAll("/?$", "/"));
  }

  static void check(String path, boolean video) {
    if (path.isEmpty()) return;
    String allowed = video ? "mp4" : "png|jpg|jpeg|webp";
    if (!path.matches("/media/(uploads/)?[a-zA-Z0-9_-]+\\.(" + allowed + ")"))
      throw MallException.bad("请选择有效的商城素材");
  }
}

@RestController
class MediaEndpoints {
  final Auth auth;
  final Media media;

  MediaEndpoints(Auth auth, Media media) {
    this.auth = auth;
    this.media = media;
  }

  @PostMapping("/api/admin/media")
  Map<String, String> upload(HttpServletRequest req, @RequestParam MultipartFile file)
      throws IOException {
    auth.admin(req);
    byte[] h;
    try (var stream = file.getInputStream()) {
      h = stream.readNBytes(16);
    }
    String sig = HexFormat.of().formatHex(h), ext;
    if (sig.startsWith("ffd8ff")) ext = "jpg";
    else if (sig.startsWith("89504e470d0a1a0a")) ext = "png";
    else if (sig.startsWith("52494646")
        && sig.length() >= 24
        && sig.substring(16, 24).equals("57454250")) ext = "webp";
    else if (sig.length() >= 16 && sig.substring(8, 16).equals("66747970")) ext = "mp4";
    else throw MallException.bad("请选择 JPG、PNG、WebP 图片或 MP4 视频");
    Files.createDirectories(media.dir);
    String name = Auth.id() + "." + ext;
    file.transferTo(media.dir.resolve(name));
    return Map.of("path", "/media/uploads/" + name);
  }
}
