package com.personalfinance.BudgetManager.Controller;

import com.personalfinance.BudgetManager.DTO.*;
import com.personalfinance.BudgetManager.Services.ReportService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/report")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/monthly")
    public ResponseEntity<MonthlyReportDTO> getMonthlyReport(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam int month,
            @RequestParam int year,
            @RequestParam(required = false) String currency,
            @RequestParam(required = false) Long groupId) {

        MonthlyReportDTO report = reportService.getMonthlyReport(userDetails.getUsername(), month, year, groupId, currency);
        return ResponseEntity.ok(report);
    }

    @GetMapping("/cumulative")
    public ResponseEntity<CumulativeReportDTO> getCumulativeReport(
            @RequestParam int month,
            @RequestParam int year,
            @RequestParam(required = false) String currency,
            @RequestParam(required = false) Long groupId,
            @AuthenticationPrincipal UserDetails userDetails) {

        CumulativeReportDTO report = reportService.getCumulativeReport(
                userDetails.getUsername(), month, year, groupId, currency);

        return ResponseEntity.ok(report);
    }

    @GetMapping("/comprehensive")
    public ResponseEntity<ComprehensiveReportDTO> getComprehensiveReport(
            @RequestParam int month,
            @RequestParam int year,
            @RequestParam(required = false) String currency,
            @RequestParam(required = false) Long groupId,
            @AuthenticationPrincipal UserDetails userDetails) {

        ComprehensiveReportDTO report = reportService.getComprehensiveReport(
                userDetails.getUsername(), month, year, groupId, currency);

        return ResponseEntity.ok(report);
    }

    @GetMapping("/balance-history")
    public ResponseEntity<List<BalanceAtDateDTO>> getBalanceHistory(
            @RequestParam int month,
            @RequestParam int year,
            @RequestParam(defaultValue = "12") int months,
            @RequestParam(required = false) String currency,
            @RequestParam(required = false) Long groupId,
            @AuthenticationPrincipal UserDetails userDetails) {

        return ResponseEntity.ok(reportService.getBalanceHistory(
                userDetails.getUsername(), month, year, months, groupId, currency));
    }

    @GetMapping("/balances")
    public ResponseEntity<Map<String, BalanceAtDateDTO>> getCurrentBalances(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(required = false) Long groupId) {
        return ResponseEntity.ok(reportService.getCurrentBalances(userDetails.getUsername(), groupId));
    }
}
