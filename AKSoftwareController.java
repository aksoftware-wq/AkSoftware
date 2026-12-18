package com.aksoftware.controller;

import com.itextpdf.text.*;
import com.itextpdf.text.pdf.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class AKSoftwareController {

    @Autowired
    private JdbcTemplate jdbc;

    private static final DateTimeFormatter OUT_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @GetMapping("/dashboard")
    public Map<String, Object> getDashboard() {
        Map<String, Object> res = new HashMap<>();
        List<Map<String, Object>> stock = jdbc.queryForList("SELECT * FROM stock");
        res.put("stock", stock);

        Map<String, Object> txnSum = jdbc.queryForMap(
            "SELECT COALESCE(SUM(CASE WHEN txn_type='SALE' THEN total_amount ELSE 0 END),0) AS sales, " +
            "COALESCE(SUM(CASE WHEN txn_type='PURCHASE' THEN total_amount ELSE 0 END),0) AS purchase FROM transactions"
        );
        double sales = ((Number) txnSum.get("sales")).doubleValue();
        double purchase = ((Number) txnSum.get("purchase")).doubleValue();
        Double expObj = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM expenses", Double.class);
        double expense = expObj != null ? expObj : 0.0;

        res.put("totalSales", sales);
        res.put("totalPurchase", purchase);
        res.put("totalExpense", expense);
        res.put("netPnL", sales - (purchase + expense));
        return res;
    }

    @GetMapping("/transactions")
    public List<Map<String, Object>> getTransactions() {
        return jdbc.queryForList(
            "SELECT t.*, p.party_name FROM transactions t LEFT JOIN parties p ON t.party_id = p.party_id ORDER BY t.txn_id DESC"
        );
    }

    @PostMapping("/transactions")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> addTransaction(@RequestBody Map<String, Object> body) {
        try {
            String type = body.get("txnType").toString();
            String billNo = "BILL-" + (System.currentTimeMillis() % 100000);
            int partyId = Integer.parseInt(body.get("partyId").toString());
            double paid = body.get("paid") != null ? Double.parseDouble(body.get("paid").toString()) : 0.0;
            String companyName = body.get("companyName") != null ? body.get("companyName").toString() : "";
            String remarks = body.get("remarks") != null ? body.get("remarks").toString() : "";
            String vehicleNo = body.get("vehicleNo") != null ? body.get("vehicleNo").toString() : "";
            LocalDate txnDate = body.get("txnDate") != null && !body.get("txnDate").toString().isEmpty()
                ? LocalDate.parse(body.get("txnDate").toString()) : LocalDate.now();

            List<Map<String, Object>> items = new ArrayList<>();
            if (body.get("items") instanceof List) {
                items = (List<Map<String, Object>>) body.get("items");
            } else {
                items.add(body);
            }

            if ("SALE".equals(type)) {
                Map<String, Double> reqByItem = new HashMap<>();
                for (Map<String, Object> it : items) {
                    String item = it.get("itemName").toString();
                    double w = Double.parseDouble(it.get("weight").toString());
                    reqByItem.put(item, reqByItem.getOrDefault(item, 0.0) + w);
                }
                for (Map.Entry<String, Double> e : reqByItem.entrySet()) {
                    Double avail = jdbc.queryForObject("SELECT available_weight_kg FROM stock WHERE item_name = ?", Double.class, e.getKey());
                    if (avail == null || avail < e.getValue()) {
                        return ResponseEntity.badRequest().body(Map.of("error", "Insufficient Stock for " + e.getKey() + "! Available: " + (avail == null ? 0 : avail) + " kg"));
                    }
                }
            }

            double remainingPaid = paid;
            for (int i = 0; i < items.size(); i++) {
                Map<String, Object> it = items.get(i);
                String item = it.get("itemName").toString();
                double weight = Double.parseDouble(it.get("weight").toString());
                double rate = Double.parseDouble(it.get("rate").toString());
                double tcs = it.get("tcs") != null && !it.get("tcs").toString().isEmpty()
                    ? Double.parseDouble(it.get("tcs").toString()) : 0.0;
                int birds = it.get("birds") != null && !it.get("birds").toString().isEmpty()
                    ? Integer.parseInt(it.get("birds").toString()) : 0;

                double total = (weight * rate) + tcs;
                double itemPaid = (i == items.size() - 1) ? remainingPaid : Math.min(remainingPaid, total);
                remainingPaid = Math.max(0.0, remainingPaid - itemPaid);
                double due = total - itemPaid;

                if ("SALE".equals(type)) {
                    jdbc.update("UPDATE stock SET available_weight_kg = available_weight_kg - ? WHERE item_name = ?", weight, item);
                } else {
                    jdbc.update(
                        "UPDATE stock SET avg_purchase_rate = ((available_weight_kg * avg_purchase_rate) + ?) / NULLIF(available_weight_kg + ?, 0), " +
                        "available_weight_kg = available_weight_kg + ? WHERE item_name = ?", total, weight, weight, item
                    );
                }

                jdbc.update(
                    "INSERT INTO transactions (bill_no, txn_date, txn_type, party_id, company_name, remarks, vehicle_no, item_name, birds_count, net_weight_kg, rate_per_kg, tcs_amount, total_amount, paid_amount, balance_due) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    billNo, txnDate, type, partyId, companyName, remarks, vehicleNo, item, birds, weight, rate, tcs, total, itemPaid, due
                );
            }
            return ResponseEntity.ok(Map.of("message", type + " Saved Successfully!", "billNo", billNo));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/transactions/item/{txnId}")
    public ResponseEntity<?> deleteTransactionItem(@PathVariable int txnId) {
        try {
            List<Map<String, Object>> list = jdbc.queryForList("SELECT * FROM transactions WHERE txn_id = ?", txnId);
            if (list.isEmpty()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Entry not found"));
            }
            Map<String, Object> txn = list.get(0);
            String type = String.valueOf(txn.get("txn_type"));
            String item = String.valueOf(txn.get("item_name"));
            double weight = ((Number) txn.get("net_weight_kg")).doubleValue();

            if ("SALE".equals(type)) {
                jdbc.update("UPDATE stock SET available_weight_kg = available_weight_kg + ? WHERE item_name = ?", weight, item);
            } else {
                jdbc.update("UPDATE stock SET available_weight_kg = GREATEST(0, available_weight_kg - ?) WHERE item_name = ?", weight, item);
            }
            jdbc.update("DELETE FROM transactions WHERE txn_id = ?", txnId);
            return ResponseEntity.ok(Map.of("message", "Item deleted & stock updated!"));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/transactions/{billNo}")
    public ResponseEntity<?> deleteTransaction(@PathVariable String billNo) {
        try {
            List<Map<String, Object>> list = jdbc.queryForList("SELECT * FROM transactions WHERE bill_no = ?", billNo);
            if (list.isEmpty()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Bill not found: " + billNo));
            }
            for (Map<String, Object> txn : list) {
                String type = String.valueOf(txn.get("txn_type"));
                String item = String.valueOf(txn.get("item_name"));
                double weight = ((Number) txn.get("net_weight_kg")).doubleValue();
                if ("SALE".equals(type)) {
                    jdbc.update("UPDATE stock SET available_weight_kg = available_weight_kg + ? WHERE item_name = ?", weight, item);
                } else {
                    jdbc.update("UPDATE stock SET available_weight_kg = GREATEST(0, available_weight_kg - ?) WHERE item_name = ?", weight, item);
                }
            }
            jdbc.update("DELETE FROM transactions WHERE bill_no = ?", billNo);
            return ResponseEntity.ok(Map.of("message", "Entry deleted & stock updated!"));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/parties")
    public List<Map<String, Object>> getParties() {
        return jdbc.queryForList("SELECT * FROM parties ORDER BY party_id DESC");
    }

    @PostMapping("/parties")
    public Map<String, String> addParty(@RequestBody Map<String, Object> body) {
        double openBal = body.get("openingBalance") != null && !body.get("openingBalance").toString().isEmpty()
            ? Double.parseDouble(body.get("openingBalance").toString()) : 0.0;
        jdbc.update("INSERT INTO parties (party_name, party_type, phone, address, gst_no, opening_balance) VALUES (?, ?, ?, ?, ?, ?)",
            body.get("partyName"), body.get("partyType"), body.get("phone"),
            body.getOrDefault("address", ""), body.getOrDefault("gstNo", ""), openBal);
        return Map.of("message", "Party Added Successfully!");
    }

    @PutMapping("/parties/{partyId}/opening-balance")
    public Map<String, String> updateOpeningBalance(@PathVariable int partyId, @RequestBody Map<String, Object> body) {
        double openBal = body.get("openingBalance") != null ? Double.parseDouble(body.get("openingBalance").toString()) : 0.0;
        jdbc.update("UPDATE parties SET opening_balance = ? WHERE party_id = ?", openBal, partyId);
        return Map.of("message", "Previous Balance Updated!");
    }

    @DeleteMapping("/parties/{partyId}")
    public ResponseEntity<?> deleteParty(@PathVariable int partyId) {
        Integer txnCount = jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE party_id = ?", Integer.class, partyId);
        Integer payCount = jdbc.queryForObject("SELECT COUNT(*) FROM party_payments WHERE party_id = ?", Integer.class, partyId);
        if ((txnCount != null && txnCount > 0) || (payCount != null && payCount > 0)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Is party ke bills ya payments maujood hain. Pehle unhe delete karein."));
        }
        jdbc.update("DELETE FROM parties WHERE party_id = ?", partyId);
        return ResponseEntity.ok(Map.of("message", "Party Deleted!"));
    }

    @GetMapping("/expenses")
    public List<Map<String, Object>> getExpenses() {
        return jdbc.queryForList("SELECT * FROM expenses ORDER BY expense_id DESC");
    }

    @PostMapping("/expenses")
    public Map<String, String> addExpense(@RequestBody Map<String, Object> body) {
        jdbc.update("INSERT INTO expenses (expense_date, category, amount, notes) VALUES (?, ?, ?, ?)",
            LocalDate.now(), body.get("category"), Double.parseDouble(body.get("amount").toString()), body.get("notes"));
        return Map.of("message", "Expense Recorded!");
    }

    @DeleteMapping("/expenses/{expenseId}")
    public ResponseEntity<?> deleteExpense(@PathVariable int expenseId) {
        jdbc.update("DELETE FROM expenses WHERE expense_id = ?", expenseId);
        return ResponseEntity.ok(Map.of("message", "Expense Deleted!"));
    }

    @PostMapping("/mortality")
    public ResponseEntity<?> addMortality(@RequestBody Map<String, Object> body) {
        String item = body.get("itemName").toString();
        double lossWt = Double.parseDouble(body.get("lossWeight").toString());
        Double avail = jdbc.queryForObject("SELECT available_weight_kg FROM stock WHERE item_name = ?", Double.class, item);
        if (avail == null || avail < lossWt) {
            return ResponseEntity.badRequest().body(Map.of("error", "Stock kam hai! Available: " + (avail == null ? 0 : avail) + " kg"));
        }
        jdbc.update("INSERT INTO mortality_logs (log_date, item_name, loss_weight_kg, reason) VALUES (?, ?, ?, ?)",
            LocalDate.now(), item, lossWt, body.get("reason"));
        jdbc.update("UPDATE stock SET available_weight_kg = available_weight_kg - ? WHERE item_name = ?", lossWt, item);
        return ResponseEntity.ok(Map.of("message", "Weight Loss Deducted!"));
    }

    @GetMapping("/ledger/{partyId}")
    public List<Map<String, Object>> getLedger(@PathVariable int partyId) {
        Double openObj = jdbc.queryForObject("SELECT COALESCE(opening_balance, 0) FROM parties WHERE party_id = ?", Double.class, partyId);
        double running = openObj != null ? openObj : 0.0;

        String sql =
            "SELECT 'TXN' AS entryType, CAST(txn_id AS CHAR) AS entryId, txn_date AS dt, bill_no AS ref, " +
            "COALESCE(company_name,'') AS companyName, COALESCE(remarks,'') AS remarks, COALESCE(vehicle_no,'') AS vehicleNo, " +
            "UPPER(item_name) AS item, COALESCE(birds_count,0) AS birds, net_weight_kg AS netWeight, rate_per_kg AS rate, " +
            "COALESCE(tcs_amount,0) AS tcs, CONCAT(txn_type, ' - ', item_name, ' (', net_weight_kg, ' kg)') AS details, " +
            "total_amount AS billAmt, paid_amount AS paidAmt, txn_id AS sortId " +
            "FROM transactions WHERE party_id = ? " +
            "UNION ALL " +
            "SELECT 'PAYMENT' AS entryType, CAST(payment_id AS CHAR) AS entryId, payment_date AS dt, CONCAT('PAY-', payment_id) AS ref, " +
            "'' AS companyName, COALESCE(remarks,'') AS remarks, '' AS vehicleNo, " +
            "CONCAT(payment_mode, CASE WHEN remarks IS NOT NULL AND remarks <> '' THEN CONCAT(' - ', remarks) ELSE '' END) AS item, " +
            "0 AS birds, 0.00 AS netWeight, 0.00 AS rate, 0.00 AS tcs, " +
            "CONCAT('Payment (', payment_mode, ') ', COALESCE(remarks,'')) AS details, " +
            "0.00 AS billAmt, amount AS paidAmt, payment_id AS sortId " +
            "FROM party_payments WHERE party_id = ? ORDER BY dt ASC, sortId ASC";
        List<Map<String, Object>> rows = jdbc.queryForList(sql, partyId, partyId);
        for (Map<String, Object> r : rows) {
            double b = ((Number) r.get("billAmt")).doubleValue();
            double p = ((Number) r.get("paidAmt")).doubleValue();
            running += (b - p);
            r.put("balance", running);
        }
        return rows;
    }

    @PostMapping("/payments")
    public Map<String, String> addPayment(@RequestBody Map<String, Object> body) {
        LocalDate payDate = body.get("paymentDate") != null && !body.get("paymentDate").toString().isEmpty()
            ? LocalDate.parse(body.get("paymentDate").toString()) : LocalDate.now();
        jdbc.update("INSERT INTO party_payments (payment_date, party_id, payment_mode, amount, remarks) VALUES (?, ?, ?, ?, ?)",
            payDate, Integer.parseInt(body.get("partyId").toString()), body.get("mode"),
            Double.parseDouble(body.get("amount").toString()), body.get("remarks"));
        return Map.of("message", "Payment Recorded!");
    }

    @DeleteMapping("/payments/{paymentId}")
    public ResponseEntity<?> deletePayment(@PathVariable int paymentId) {
        jdbc.update("DELETE FROM party_payments WHERE payment_id = ?", paymentId);
        return ResponseEntity.ok(Map.of("message", "Payment Deleted!"));
    }

    @GetMapping("/export/pdf/{billNo}")
    public ResponseEntity<byte[]> downloadBillPdf(@PathVariable String billNo,
            @RequestParam(required = false, defaultValue = "") String shopName,
            @RequestParam(required = false, defaultValue = "") String shopAddress,
            @RequestParam(required = false, defaultValue = "") String shopMobile) throws Exception {
        List<Map<String, Object>> billItems = jdbc.queryForList(
            "SELECT t.*, p.party_name, COALESCE(p.gst_no,'') AS gst_no, COALESCE(p.opening_balance, 0) AS opening_balance " +
            "FROM transactions t JOIN parties p ON t.party_id = p.party_id WHERE t.bill_no = ? ORDER BY t.txn_id ASC", billNo);

        Map<String, Object> first = billItems.get(0);
        int partyId = ((Number) first.get("party_id")).intValue();
        int firstTxnId = ((Number) first.get("txn_id")).intValue();
        String billDate = String.valueOf(first.get("txn_date")).substring(0, 10);

        double openingBal = first.get("opening_balance") != null ? ((Number) first.get("opening_balance")).doubleValue() : 0.0;

        Double priorTxnNet = jdbc.queryForObject(
            "SELECT COALESCE(SUM(total_amount - paid_amount), 0) FROM transactions " +
            "WHERE party_id = ? AND bill_no <> ? AND (txn_date < ? OR (txn_date = ? AND txn_id < ?))",
            Double.class, partyId, billNo, billDate, billDate, firstTxnId
        );

        Double priorPayments = jdbc.queryForObject(
            "SELECT COALESCE(SUM(amount), 0) FROM party_payments WHERE party_id = ? AND payment_date < ?",
            Double.class, partyId, billDate
        );

        double prevBal = openingBal + (priorTxnNet != null ? priorTxnNet : 0.0) - (priorPayments != null ? priorPayments : 0.0);

        List<Map<String, Object>> rows = new ArrayList<>();
        double running = prevBal;
        double totalPaid = 0.0;

        for (Map<String, Object> txn : billItems) {
            double totalAmt = ((Number) txn.get("total_amount")).doubleValue();
            totalPaid += ((Number) txn.get("paid_amount")).doubleValue();
            running += totalAmt;

            Map<String, Object> saleRow = new HashMap<>();
            saleRow.put("dt", txn.get("txn_date"));
            saleRow.put("companyName", txn.getOrDefault("company_name", ""));
            saleRow.put("remarks", txn.getOrDefault("remarks", ""));
            saleRow.put("vehicleNo", txn.getOrDefault("vehicle_no", ""));
            saleRow.put("item", String.valueOf(txn.get("item_name")).toUpperCase());
            saleRow.put("birds", txn.getOrDefault("birds_count", 0));
            saleRow.put("netWeight", txn.get("net_weight_kg"));
            saleRow.put("rate", txn.get("rate_per_kg"));
            saleRow.put("tcs", txn.getOrDefault("tcs_amount", 0.0));
            saleRow.put("billAmt", totalAmt);
            saleRow.put("paidAmt", 0.0);
            saleRow.put("balance", running);
            rows.add(saleRow);
        }

        if (totalPaid > 0) {
            running -= totalPaid;
            Map<String, Object> payRow = new HashMap<>();
            payRow.put("dt", first.get("txn_date"));
            payRow.put("companyName", "");
            payRow.put("remarks", "");
            payRow.put("vehicleNo", "");
            payRow.put("item", "PAID (" + billNo + ")");
            payRow.put("birds", 0);
            payRow.put("netWeight", 0.0);
            payRow.put("rate", 0.0);
            payRow.put("tcs", 0.0);
            payRow.put("billAmt", 0.0);
            payRow.put("paidAmt", totalPaid);
            payRow.put("balance", running);
            rows.add(payRow);
        }

        String dtStr = formatDate(first.get("txn_date"));
        byte[] pdfBytes = buildCustomerLedgerStylePdf(
            shopName, shopAddress, shopMobile,
            String.valueOf(first.get("party_name")),
            String.valueOf(first.getOrDefault("gst_no", "")),
            dtStr, dtStr, prevBal, rows
        );

        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + String.valueOf(first.get("party_name")).trim().replaceAll("[^a-zA-Z0-9_-]+", "_") + "_" + billNo + ".pdf")
            .contentType(MediaType.APPLICATION_PDF)
            .body(pdfBytes);
    }

    @GetMapping("/export/ledger-pdf/{partyId}")
    public ResponseEntity<byte[]> downloadLedgerPdf(
            @PathVariable int partyId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false, defaultValue = "") String shopName,
            @RequestParam(required = false, defaultValue = "") String shopAddress,
            @RequestParam(required = false, defaultValue = "") String shopMobile) throws Exception {

        Map<String, Object> party = jdbc.queryForMap("SELECT * FROM parties WHERE party_id = ?", partyId);
        double prevBal = party.get("opening_balance") != null ? ((Number) party.get("opening_balance")).doubleValue() : 0.0;
        List<Map<String, Object>> allRows = getLedger(partyId);

        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> r : allRows) {
            String rawDt = String.valueOf(r.get("dt"));
            if (from != null && !from.isEmpty() && rawDt.compareTo(from) < 0) {
                prevBal += (((Number) r.get("billAmt")).doubleValue() - ((Number) r.get("paidAmt")).doubleValue());
                continue;
            }
            if (to != null && !to.isEmpty() && rawDt.compareTo(to) > 0) continue;
            filtered.add(r);
        }

        List<Map<String, Object>> expanded = new ArrayList<>();
        double running = prevBal;
        String minDt = null;
        String maxDt = null;

        for (Map<String, Object> r : filtered) {
            String rawDt = String.valueOf(r.get("dt"));
            if (minDt == null || rawDt.compareTo(minDt) < 0) minDt = rawDt;
            if (maxDt == null || rawDt.compareTo(maxDt) > 0) maxDt = rawDt;

            double b = ((Number) r.get("billAmt")).doubleValue();
            double p = ((Number) r.get("paidAmt")).doubleValue();
            String entryType = String.valueOf(r.get("entryType"));

            if ("TXN".equals(entryType)) {
                running += b;
                Map<String, Object> saleRow = new HashMap<>(r);
                saleRow.put("billAmt", b);
                saleRow.put("paidAmt", 0.0);
                saleRow.put("balance", running);
                expanded.add(saleRow);
                if (p > 0) {
                    running -= p;
                    Map<String, Object> payRow = new HashMap<>();
                    payRow.put("dt", r.get("dt"));
                    payRow.put("companyName", "");
                    payRow.put("remarks", "");
                    payRow.put("vehicleNo", "");
                    payRow.put("item", "PAID (" + r.get("ref") + ")");
                    payRow.put("birds", 0);
                    payRow.put("netWeight", 0.0);
                    payRow.put("rate", 0.0);
                    payRow.put("tcs", 0.0);
                    payRow.put("billAmt", 0.0);
                    payRow.put("paidAmt", p);
                    payRow.put("balance", running);
                    expanded.add(payRow);
                }
            } else {
                running -= p;
                Map<String, Object> payRow = new HashMap<>(r);
                payRow.put("billAmt", 0.0);
                payRow.put("paidAmt", p);
                payRow.put("balance", running);
                expanded.add(payRow);
            }
        }

        String fromStr = from != null && !from.isEmpty() ? formatDate(from) : (minDt != null ? formatDate(minDt) : formatDate(LocalDate.now()));
        String toStr = to != null && !to.isEmpty() ? formatDate(to) : (maxDt != null ? formatDate(maxDt) : formatDate(LocalDate.now()));

        byte[] pdfBytes = buildCustomerLedgerStylePdf(
            shopName, shopAddress, shopMobile,
            String.valueOf(party.get("party_name")),
            String.valueOf(party.getOrDefault("gst_no", "")),
            fromStr, toStr, prevBal, expanded
        );

        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + String.valueOf(party.get("party_name")).trim().replaceAll("[^a-zA-Z0-9_-]+", "_") + "_Ledger.pdf")
            .contentType(MediaType.APPLICATION_PDF)
            .body(pdfBytes);
    }

    private byte[] buildCustomerLedgerStylePdf(
            String shopName, String shopAddr, String shopMob,
            String customerName, String gstNo,
            String fromDate, String toDate,
            double prevBalance,
            List<Map<String, Object>> rows) throws Exception {

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), 20, 20, 20, 20);
        PdfWriter.getInstance(doc, out);
        doc.open();

        BaseColor greenBg = new BaseColor(144, 238, 144);
        BaseColor greenText = new BaseColor(0, 128, 0);
        BaseColor blueText = new BaseColor(0, 0, 210);
        BaseColor redText = new BaseColor(205, 0, 0);

        Font shopFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, BaseColor.BLACK);
        Font addrFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, BaseColor.BLACK);
        Font ledgerTitleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, BaseColor.BLACK);
        Font metaGreenFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, greenText);
        Font balanceRedFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, redText);

        Font thFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, BaseColor.BLACK);
        Font tdFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, BaseColor.BLACK);
        Font tdBlue = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, blueText);
        Font tdGreen = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, greenText);
        Font tdRed = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, redText);

        double closingBal = rows.isEmpty() ? prevBalance : ((Number) rows.get(rows.size() - 1).get("balance")).doubleValue();

        PdfPTable headerBox = new PdfPTable(2);
        headerBox.setWidthPercentage(100);
        headerBox.setWidths(new float[]{1.7f, 1.0f});

        PdfPCell leftCell = new PdfPCell();
        leftCell.setPadding(8);
        leftCell.setBorderColor(BaseColor.BLACK);
        leftCell.setBorderWidth(1f);
        if (shopName != null && !shopName.isEmpty()) leftCell.addElement(new Paragraph(shopName.toUpperCase(), shopFont));
        if (!shopAddr.isEmpty()) leftCell.addElement(new Paragraph(shopAddr.toUpperCase(), addrFont));
        if (!shopMob.isEmpty()) leftCell.addElement(new Paragraph("MOB: " + shopMob, addrFont));
        headerBox.addCell(leftCell);

        PdfPCell rightCell = new PdfPCell();
        rightCell.setPadding(8);
        rightCell.setBorderColor(BaseColor.BLACK);
        rightCell.setBorderWidth(1f);
        Paragraph pTitle = new Paragraph("CUSTOMER LEDGER", ledgerTitleFont);
        pTitle.setAlignment(Element.ALIGN_CENTER);
        rightCell.addElement(pTitle);

        Paragraph pDates = new Paragraph("FROM : " + fromDate + "     TO : " + toDate, metaGreenFont);
        pDates.setAlignment(Element.ALIGN_CENTER);
        rightCell.addElement(pDates);

        Paragraph pCust = new Paragraph("CUSTOMER: " + customerName.toUpperCase(), metaGreenFont);
        pCust.setAlignment(Element.ALIGN_CENTER);
        rightCell.addElement(pCust);

        Paragraph pGst = new Paragraph("GST NO: " + (gstNo == null ? "" : gstNo), metaGreenFont);
        pGst.setAlignment(Element.ALIGN_CENTER);
        rightCell.addElement(pGst);

        Paragraph pBal = new Paragraph("BALANCE : " + fmtIn(closingBal), balanceRedFont);
        pBal.setAlignment(Element.ALIGN_CENTER);
        pBal.setSpacingBefore(4);
        rightCell.addElement(pBal);

        headerBox.addCell(rightCell);
        doc.add(headerBox);

        float[] colWidths = {1.15f, 1.25f, 1.0f, 1.2f, 1.4f, 0.7f, 1.0f, 0.9f, 0.75f, 1.2f, 1.2f, 1.2f};
        PdfPTable tbl = new PdfPTable(colWidths);
        tbl.setWidthPercentage(100);
        tbl.setHeaderRows(1);

        String[] headers = {"DATE", "COMPANY NAME", "REMARKS", "VEHICLE", "ITEM", "BIRDS", "N.WT", "PRICE", "TCS", "SALES", "RECEIPTS", "BALANCE"};
        for (String h : headers) {
            PdfPCell c = new PdfPCell(new Phrase(h, thFont));
            c.setBackgroundColor(greenBg);
            c.setHorizontalAlignment(Element.ALIGN_CENTER);
            c.setVerticalAlignment(Element.ALIGN_MIDDLE);
            c.setPadding(5);
            c.setBorderColor(BaseColor.BLACK);
            c.setBorderWidth(0.8f);
            tbl.addCell(c);
        }

        // PREVIOUS BALANCE Row
        PdfPCell prevLabel = new PdfPCell(new Phrase("PREVIOUS BALANCE", thFont));
        prevLabel.setColspan(4);
        prevLabel.setHorizontalAlignment(Element.ALIGN_CENTER);
        prevLabel.setPadding(4);
        prevLabel.setBorderColor(BaseColor.BLACK);
        tbl.addCell(prevLabel);
        for (int i = 0; i < 5; i++) tbl.addCell(emptyCell());
        tbl.addCell(numCell(fmtIn(prevBalance), tdBlue, null));
        tbl.addCell(emptyCell());
        tbl.addCell(numCell(fmtIn(prevBalance), tdRed, null));

        int totalBirds = 0;
        double totalNwt = 0, totalTcs = 0, totalSales = 0, totalReceipts = 0;

        for (Map<String, Object> r : rows) {
            double bAmt = ((Number) r.get("billAmt")).doubleValue();
            double pAmt = ((Number) r.get("paidAmt")).doubleValue();
            double bal = ((Number) r.get("balance")).doubleValue();
            int birds = r.get("birds") != null ? ((Number) r.get("birds")).intValue() : 0;
            double nwt = r.get("netWeight") != null ? ((Number) r.get("netWeight")).doubleValue() : 0.0;
            double rate = r.get("rate") != null ? ((Number) r.get("rate")).doubleValue() : 0.0;
            double tcs = r.get("tcs") != null ? ((Number) r.get("tcs")).doubleValue() : 0.0;

            boolean isSaleRow = bAmt > 0;
            totalBirds += birds;
            totalNwt += nwt;
            totalTcs += tcs;
            totalSales += bAmt;
            totalReceipts += pAmt;

            tbl.addCell(textCell(formatDate(r.get("dt")), tdFont, Element.ALIGN_CENTER));
            tbl.addCell(textCell(str(r.get("companyName")), tdFont, Element.ALIGN_LEFT));
            tbl.addCell(textCell(str(r.get("remarks")), tdFont, Element.ALIGN_LEFT));
            tbl.addCell(textCell(str(r.get("vehicleNo")), tdFont, Element.ALIGN_CENTER));
            tbl.addCell(textCell(str(r.get("item")), tdFont, Element.ALIGN_LEFT));
            tbl.addCell(numCell(isSaleRow ? String.valueOf(birds) : "", tdFont, null));
            tbl.addCell(numCell(isSaleRow ? fmtIn(nwt) : "", tdFont, null));
            tbl.addCell(numCell(isSaleRow ? fmtIn(rate) : "", tdFont, null));
            tbl.addCell(numCell(isSaleRow ? fmtIn(tcs) : "", tdFont, null));
            tbl.addCell(numCell(bAmt > 0 ? fmtIn(bAmt) : "", tdBlue, null));
            tbl.addCell(numCell(pAmt > 0 ? fmtIn(pAmt) : "", tdGreen, null));
            tbl.addCell(numCell(fmtIn(bal), tdRed, null));
        }

        double avgPrice = totalNwt > 0 ? (totalSales / totalNwt) : 0.0;

        // BETWEEN DAYS TOTAL
        PdfPCell bdLabel = new PdfPCell(new Phrase("BETWEEN DAYS TOTAL", thFont));
        bdLabel.setColspan(3);
        bdLabel.setBackgroundColor(greenBg);
        bdLabel.setHorizontalAlignment(Element.ALIGN_CENTER);
        bdLabel.setPadding(5);
        bdLabel.setBorderColor(BaseColor.BLACK);
        tbl.addCell(bdLabel);
        tbl.addCell(bgCell("", greenBg));
        tbl.addCell(bgCell("", greenBg));
        tbl.addCell(numCell(String.valueOf(totalBirds), tdFont, greenBg));
        tbl.addCell(numCell(fmtIn(totalNwt), tdFont, greenBg));
        tbl.addCell(numCell(fmtIn(avgPrice), tdFont, greenBg));
        tbl.addCell(numCell(fmtIn(totalTcs), tdFont, greenBg));
        tbl.addCell(numCell(fmtIn(totalSales), tdBlue, greenBg));
        tbl.addCell(numCell(fmtIn(totalReceipts), tdGreen, greenBg));
        tbl.addCell(bgCell("", greenBg));

        // GRAND TOTAL
        PdfPCell gtLabel = new PdfPCell(new Phrase("GRAND TOTAL", thFont));
        gtLabel.setColspan(9);
        gtLabel.setBackgroundColor(greenBg);
        gtLabel.setHorizontalAlignment(Element.ALIGN_CENTER);
        gtLabel.setPadding(5);
        gtLabel.setBorderColor(BaseColor.BLACK);
        tbl.addCell(gtLabel);
        tbl.addCell(numCell(fmtIn(prevBalance + totalSales), tdBlue, greenBg));
        tbl.addCell(numCell(fmtIn(totalReceipts), tdGreen, greenBg));
        tbl.addCell(bgCell("", greenBg));

        // CLOSING BALANCE
        PdfPCell cbLabel = new PdfPCell(new Phrase("CLOSING BALANCE", thFont));
        cbLabel.setColspan(9);
        cbLabel.setBackgroundColor(greenBg);
        cbLabel.setHorizontalAlignment(Element.ALIGN_CENTER);
        cbLabel.setPadding(5);
        cbLabel.setBorderColor(BaseColor.BLACK);
        tbl.addCell(cbLabel);
        tbl.addCell(numCell(fmtIn(closingBal), tdBlue, greenBg));
        tbl.addCell(bgCell("", greenBg));
        tbl.addCell(bgCell("", greenBg));

        doc.add(tbl);

        Paragraph footer = new Paragraph("Powered by AK Software", FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, BaseColor.BLACK));
        footer.setAlignment(Element.ALIGN_CENTER);
        footer.setSpacingBefore(6);
        doc.add(footer);

        doc.close();
        return out.toByteArray();
    }

    private PdfPCell emptyCell() {
        PdfPCell c = new PdfPCell(new Phrase(""));
        c.setPadding(4);
        c.setBorderColor(BaseColor.BLACK);
        return c;
    }

    private PdfPCell bgCell(String txt, BaseColor bg) {
        PdfPCell c = new PdfPCell(new Phrase(txt));
        c.setBackgroundColor(bg);
        c.setPadding(5);
        c.setBorderColor(BaseColor.BLACK);
        return c;
    }

    private PdfPCell textCell(String txt, Font f, int align) {
        PdfPCell c = new PdfPCell(new Phrase(txt, f));
        c.setHorizontalAlignment(align);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        c.setPadding(4);
        c.setBorderColor(BaseColor.BLACK);
        return c;
    }

    private PdfPCell numCell(String txt, Font f, BaseColor bg) {
        PdfPCell c = new PdfPCell(new Phrase(txt, f));
        c.setHorizontalAlignment(Element.ALIGN_RIGHT);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        c.setPadding(4);
        c.setBorderColor(BaseColor.BLACK);
        if (bg != null) c.setBackgroundColor(bg);
        return c;
    }

    private String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private String formatDate(Object dtObj) {
        if (dtObj == null) return "";
        try {
            return LocalDate.parse(String.valueOf(dtObj).substring(0, 10)).format(OUT_DATE);
        } catch (Exception e) {
            return String.valueOf(dtObj);
        }
    }

    private String fmtIn(double val) {
        boolean neg = val < 0;
        double abs = Math.abs(val);
        DecimalFormat df = new DecimalFormat("0.00");
        String s = df.format(abs);
        String[] parts = s.split("\\.");
        String intPart = parts[0];
        String decPart = parts[1];
        if (intPart.length() > 3) {
            String last3 = intPart.substring(intPart.length() - 3);
            String rest = intPart.substring(0, intPart.length() - 3);
            StringBuilder sb = new StringBuilder();
            while (rest.length() > 2) {
                sb.insert(0, "," + rest.substring(rest.length() - 2));
                rest = rest.substring(0, rest.length() - 2);
            }
            intPart = rest + sb + "," + last3;
        }
        return (neg ? "-" : "") + intPart + "." + decPart;
    }

    @GetMapping("/export/excel")
    public ResponseEntity<byte[]> downloadExcel() throws Exception {
        List<Map<String, Object>> list = getTransactions();
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("AK Software Report");
            String[] cols = {"Bill No", "Date", "Type", "Party", "Company", "Vehicle", "Item", "Birds", "Weight (kg)", "Rate", "TCS", "Total", "Paid", "Due"};
            Row header = sheet.createRow(0);
            for (int i = 0; i < cols.length; i++) header.createCell(i).setCellValue(cols[i]);

            int idx = 1;
            for (Map<String, Object> t : list) {
                Row r = sheet.createRow(idx++);
                r.createCell(0).setCellValue(String.valueOf(t.get("bill_no")));
                r.createCell(1).setCellValue(String.valueOf(t.get("txn_date")));
                r.createCell(2).setCellValue(String.valueOf(t.get("txn_type")));
                r.createCell(3).setCellValue(String.valueOf(t.get("party_name")));
                r.createCell(4).setCellValue(str(t.get("company_name")));
                r.createCell(5).setCellValue(str(t.get("vehicle_no")));
                r.createCell(6).setCellValue(String.valueOf(t.get("item_name")));
                r.createCell(7).setCellValue(t.get("birds_count") != null ? ((Number) t.get("birds_count")).intValue() : 0);
                r.createCell(8).setCellValue(((Number) t.get("net_weight_kg")).doubleValue());
                r.createCell(9).setCellValue(((Number) t.get("rate_per_kg")).doubleValue());
                r.createCell(10).setCellValue(t.get("tcs_amount") != null ? ((Number) t.get("tcs_amount")).doubleValue() : 0.0);
                r.createCell(11).setCellValue(((Number) t.get("total_amount")).doubleValue());
                r.createCell(12).setCellValue(((Number) t.get("paid_amount")).doubleValue());
                r.createCell(13).setCellValue(((Number) t.get("balance_due")).doubleValue());
            }
            wb.write(out);
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=AK_Software_Report.xlsx")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(out.toByteArray());
        }
    }
}
