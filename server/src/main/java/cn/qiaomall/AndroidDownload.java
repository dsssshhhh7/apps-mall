package cn.qiaomall;

import java.nio.file.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
class AndroidDownload {
  final Path apk;

  AndroidDownload(@Value("${mall.android-apk:}") String file) {
    apk = Path.of(file.isBlank() ? "artifacts/android/奇奥商城-Android.apk" : file).toAbsolutePath().normalize();
  }

  @GetMapping("/download/android")
  ResponseEntity<FileSystemResource> download() {
    if (!Files.isRegularFile(apk)) return ResponseEntity.notFound().build();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noCache())
        .contentType(MediaType.parseMediaType("application/vnd.android.package-archive"))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=qiao-mall-android.apk")
        .body(new FileSystemResource(apk));
  }
}
