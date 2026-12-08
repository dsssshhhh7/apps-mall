package cn.qiaomall;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import org.apache.commons.csv.*;
import org.apache.poi.ss.usermodel.*;
import org.springframework.web.multipart.MultipartFile;

final class ImportSheet {
  private ImportSheet() {}

  record RowData(int row, List<String> cells) {}

  static List<RowData> read(MultipartFile file, String sheetName) throws IOException {
    var rows = new ArrayList<RowData>();
    String filename = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
    if (filename.endsWith(".csv")) {
      byte[] raw = file.getBytes();
      String text;
      try {
        text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
      } catch (CharacterCodingException e) {
        text = new String(raw, Charset.forName("GB18030"));
      }
      try (var csv = CSVFormat.DEFAULT.parse(new StringReader(text.replaceFirst("^\uFEFF", "")))) {
        for (var row : csv)
          rows.add(
              new RowData(
                  Math.toIntExact(row.getRecordNumber()),
                  row.stream().map(String::strip).toList()));
      } catch (UncheckedIOException e) {
        throw MallException.bad("CSV 格式有误，请检查引号和分隔符");
      }
    } else if (filename.endsWith(".xlsx") || filename.endsWith(".xls")) {
      try (var input = file.getInputStream();
          var book = WorkbookFactory.create(input)) {
        if (book.getNumberOfSheets() == 0) throw MallException.bad("文件没有工作表");
        var sheet = book.getSheet(sheetName);
        if (sheet == null) sheet = book.getSheetAt(0);
        var fmt = new DataFormatter(Locale.CHINA);
        fmt.setUseCachedValuesForFormulaCells(true);
        for (var row : sheet) {
          var vals = new ArrayList<String>();
          for (int i = 0; i < row.getLastCellNum(); i++) {
            var cell = row.getCell(i);
            vals.add(cell == null ? "" : fmt.formatCellValue(cell).strip());
          }
          rows.add(new RowData(row.getRowNum() + 1, vals));
        }
      } catch (MallException e) {
        throw e;
      } catch (Exception e) {
        throw MallException.bad("无法读取 Excel，请检查文件格式或重新下载模板");
      }
    } else throw MallException.bad("支持 .xlsx、.xls 和 .csv");
    rows.removeIf(row -> row.cells().stream().allMatch(String::isBlank));
    if (rows.size() < 2) throw MallException.bad("文件中没有可导入的数据，请从第 2 行开始填写");
    return rows;
  }
}
