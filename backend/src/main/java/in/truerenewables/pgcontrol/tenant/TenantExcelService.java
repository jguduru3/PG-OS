package in.truerenewables.pgcontrol.tenant;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.Phones;
import in.truerenewables.pgcontrol.security.AccessGuard;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Import from the owner's existing sheet: every row is checked first and problems
 * are reported by row number. Nothing is added unless every row is valid and the
 * caller asks to commit.
 */
@Service
public class TenantExcelService {
    static final String[] HEADERS = {"Name", "Phone", "Room", "Bed", "Monthly Rent", "Deposit", "Move-in Date", "Date of Birth", "Language"};
    private static final int MAX_ROWS = 2000;
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/yyyy"), DateTimeFormatter.ofPattern("d-M-yyyy"));

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final TenantService tenants;

    public TenantExcelService(JdbcClient jdbc, AccessGuard guard, TenantService tenants) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.tenants = tenants;
    }

    public record RowError(int row, String column, String problem) {}

    public record ImportResult(int rows, int valid, List<RowError> errors, boolean committed, int added) {}

    private record Parsed(int row, String name, String phone, Long bedId, BigDecimal rent, BigDecimal deposit,
                          LocalDate moveIn, LocalDate dob, String language) {}

    @Transactional
    public ImportResult importSheet(Long propertyId, MultipartFile file, boolean commit) {
        guard.requireProperty(propertyId);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("NO_FILE", "Upload an Excel file");
        String fn = String.valueOf(file.getOriginalFilename()).toLowerCase();
        if (!fn.endsWith(".xlsx")) throw ApiException.badRequest("BAD_FILE", "Upload an .xlsx Excel file");

        // room name + bed label -> bed id, and which are free
        Map<String, Long> bedIndex = new HashMap<>();
        Set<Long> occupied = new HashSet<>();
        jdbc.sql("""
                SELECT b.id, lower(r.name) AS room, lower(b.label) AS label,
                       EXISTS (SELECT 1 FROM tenants t WHERE t.bed_id = b.id AND t.status IN ('ACTIVE','NOTICE')) AS taken
                FROM beds b JOIN rooms r ON r.id = b.room_id WHERE b.property_id = ? AND b.active""")
                .param(propertyId)
                .query(rs -> {
                    bedIndex.put(rs.getString("room") + "|" + rs.getString("label"), rs.getLong("id"));
                    if (rs.getBoolean("taken")) occupied.add(rs.getLong("id"));
                });

        List<RowError> errors = new ArrayList<>();
        List<Parsed> parsed = new ArrayList<>();
        Set<Long> bedsInSheet = new HashSet<>();
        DataFormatter fmt = new DataFormatter(Locale.ENGLISH);

        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) throw ApiException.badRequest("EMPTY_SHEET", "The sheet is empty");
            Map<String, Integer> col = new HashMap<>();
            for (Cell c : header) col.put(fmt.formatCellValue(c).trim().toLowerCase(), c.getColumnIndex());
            for (String h : new String[]{"name", "phone", "room", "bed", "monthly rent"}) {
                if (!col.containsKey(h)) throw ApiException.badRequest("MISSING_COLUMN", "Column '" + h + "' is missing. Download the template.");
            }
            int last = sheet.getLastRowNum();
            if (last - sheet.getFirstRowNum() > MAX_ROWS) throw ApiException.badRequest("TOO_MANY_ROWS", "Import at most " + MAX_ROWS + " rows at a time");

            for (int r = sheet.getFirstRowNum() + 1; r <= last; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isBlank(row, fmt)) continue;
                int display = r + 1;
                int before = errors.size();
                String name = text(row, col.get("name"), fmt);
                if (name.isEmpty() || name.length() > 120) errors.add(new RowError(display, "Name", "Name is required (max 120 characters)"));
                String phoneRaw = text(row, col.get("phone"), fmt);
                String phone = null;
                if (!Phones.isValid(phoneRaw)) errors.add(new RowError(display, "Phone", "Not a valid 10-digit mobile number"));
                else phone = Phones.normalize(phoneRaw);

                String key = text(row, col.get("room"), fmt).toLowerCase() + "|" + text(row, col.get("bed"), fmt).toLowerCase();
                Long bedId = bedIndex.get(key);
                if (bedId == null) errors.add(new RowError(display, "Room/Bed", "No such room and bed in this property"));
                else if (occupied.contains(bedId)) errors.add(new RowError(display, "Room/Bed", "This bed already has a tenant"));
                else if (!bedsInSheet.add(bedId)) errors.add(new RowError(display, "Room/Bed", "This bed appears twice in the sheet"));

                BigDecimal rent = number(row, col.get("monthly rent"), fmt);
                if (rent == null || rent.signum() < 0) errors.add(new RowError(display, "Monthly Rent", "Enter the rent as a number"));
                BigDecimal deposit = col.containsKey("deposit") ? number(row, col.get("deposit"), fmt) : BigDecimal.ZERO;
                if (deposit == null) deposit = BigDecimal.ZERO;

                LocalDate moveIn = col.containsKey("move-in date") ? date(row.getCell(col.get("move-in date")), fmt) : null;
                if (col.containsKey("move-in date") && moveIn == null && !text(row, col.get("move-in date"), fmt).isEmpty()) {
                    errors.add(new RowError(display, "Move-in Date", "Use a date like 2026-11-01"));
                }
                LocalDate dob = col.containsKey("date of birth") ? date(row.getCell(col.get("date of birth")), fmt) : null;
                String lang = col.containsKey("language") ? Lang.of(text(row, col.get("language"), fmt)).name() : "en";

                if (errors.size() == before) {
                    parsed.add(new Parsed(display, name, phone, bedId, rent, deposit, moveIn, dob, lang));
                }
            }
        } catch (IOException | org.apache.poi.EncryptedDocumentException e) {
            throw ApiException.badRequest("BAD_FILE", "Could not read this Excel file");
        }

        int total = parsed.size() + (int) errors.stream().map(RowError::row).distinct().count();
        if (!commit || !errors.isEmpty()) {
            return new ImportResult(total, parsed.size(), errors, false, 0);
        }
        for (Parsed p : parsed) {
            tenants.create(new TenantService.NewTenant(p.bedId(), p.name(), p.phone(), p.language(), p.dob(),
                    p.moveIn(), p.rent(), p.deposit(), true));
        }
        return new ImportResult(total, parsed.size(), errors, true, parsed.size());
    }

    private static boolean isBlank(Row row, DataFormatter fmt) {
        for (Cell c : row) if (!fmt.formatCellValue(c).isBlank()) return false;
        return true;
    }

    private static String text(Row row, Integer idx, DataFormatter fmt) {
        if (idx == null) return "";
        Cell c = row.getCell(idx);
        return c == null ? "" : fmt.formatCellValue(c).trim();
    }

    private static BigDecimal number(Row row, Integer idx, DataFormatter fmt) {
        String s = text(row, idx, fmt).replace(",", "").replace("₹", "").trim();
        if (s.isEmpty()) return null;
        try { return new BigDecimal(s); } catch (NumberFormatException e) { return null; }
    }

    private static LocalDate date(Cell c, DataFormatter fmt) {
        if (c == null) return null;
        if (c.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(c)) {
            return c.getLocalDateTimeCellValue().toLocalDate();
        }
        String s = fmt.formatCellValue(c).trim();
        if (s.isEmpty()) return null;
        for (DateTimeFormatter f : DATE_FORMATS) {
            try { return LocalDate.parse(s, f); } catch (DateTimeParseException ignored) { }
        }
        return null;
    }

    /** Streams every tenant in scope to .xlsx with constant memory. */
    @Transactional(readOnly = true)
    public void export(Long propertyId, OutputStream out) throws IOException {
        List<Long> scope = guard.scope(propertyId);
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200)) {
            Sheet sh = wb.createSheet("Tenants");
            String[] cols = {"Property", "Room", "Bed", "Name", "Phone", "Status", "Monthly Rent", "Deposit", "Move-in Date",
                    "Notice Date", "Move-out Date", "Date of Birth", "Language", "ID Verified", "Meals"};
            Row h = sh.createRow(0);
            for (int i = 0; i < cols.length; i++) h.createCell(i).setCellValue(cols[i]);
            int[] r = {1};
            jdbc.sql("""
                    SELECT p.name AS property, r.name AS room, b.label AS bed, t.name, t.phone, t.status, t.monthly_rent,
                           t.deposit_amount, t.move_in_date, t.notice_date, t.move_out_date, t.date_of_birth, t.language,
                           t.id_verified, t.meals_enabled
                    FROM tenants t JOIN properties p ON p.id = t.property_id
                    LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                    WHERE t.property_id IN (:scope) ORDER BY p.name, r.name, b.label, t.name""")
                    .param("scope", scope)
                    .query(rs -> {
                        Row row = sh.createRow(r[0]++);
                        row.createCell(0).setCellValue(rs.getString("property"));
                        row.createCell(1).setCellValue(nz(rs.getString("room")));
                        row.createCell(2).setCellValue(nz(rs.getString("bed")));
                        row.createCell(3).setCellValue(rs.getString("name"));
                        row.createCell(4).setCellValue(rs.getString("phone"));
                        row.createCell(5).setCellValue(rs.getString("status"));
                        row.createCell(6).setCellValue(rs.getBigDecimal("monthly_rent").doubleValue());
                        row.createCell(7).setCellValue(rs.getBigDecimal("deposit_amount").doubleValue());
                        row.createCell(8).setCellValue(nz(rs.getString("move_in_date")));
                        row.createCell(9).setCellValue(nz(rs.getString("notice_date")));
                        row.createCell(10).setCellValue(nz(rs.getString("move_out_date")));
                        row.createCell(11).setCellValue(nz(rs.getString("date_of_birth")));
                        row.createCell(12).setCellValue(rs.getString("language"));
                        row.createCell(13).setCellValue(rs.getBoolean("id_verified") ? "Yes" : "No");
                        row.createCell(14).setCellValue(rs.getBoolean("meals_enabled") ? "Yes" : "No");
                    });
            wb.write(out);
        }
    }

    /** Blank template with the expected headers. */
    public void template(OutputStream out) throws IOException {
        try (SXSSFWorkbook wb = new SXSSFWorkbook()) {
            Sheet sh = wb.createSheet("Tenants");
            Row h = sh.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) h.createCell(i).setCellValue(HEADERS[i]);
            Row ex = sh.createRow(1);
            String[] sample = {"Ravi Kumar", "9876543210", "101", "A", "8500", "10000", "2026-11-01", "2000-05-14", "te"};
            for (int i = 0; i < sample.length; i++) ex.createCell(i).setCellValue(sample[i]);
            wb.write(out);
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
