package cn.qiaomall;

import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

class MallException extends RuntimeException {
  final HttpStatus status;

  MallException(HttpStatus status, String message) {
    super(message);
    this.status = status;
  }

  static MallException bad(String message) {
    return new MallException(HttpStatus.BAD_REQUEST, message);
  }

  static MallException missing() {
    return new MallException(HttpStatus.NOT_FOUND, "记录不存在");
  }

  static MallException denied() {
    return new MallException(HttpStatus.FORBIDDEN, "当前账号无权操作");
  }
}

@RestControllerAdvice
class MallErrors {
  @ExceptionHandler(MallException.class)
  ResponseEntity<?> business(MallException e) {
    return ResponseEntity.status(e.status).body(Map.of("message", e.getMessage()));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<?> invalid(MethodArgumentNotValidException e) {
    return ResponseEntity.badRequest()
        .body(
            Map.of(
                "message", "请检查输入：" + e.getBindingResult().getFieldErrors().getFirst().getField()));
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<?> uploadTooLarge() {
    return ResponseEntity.status(413).body(Map.of("message", "文件超过 32 MB"));
  }
}
