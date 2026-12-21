package com.personalfinance.BudgetManager.Controller;

import com.personalfinance.BudgetManager.Controller.DTO.CustomUserDetails;
import com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.*;
import com.personalfinance.BudgetManager.Model.CategoryType;
import com.personalfinance.BudgetManager.Services.FinancialAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/report")
@RequiredArgsConstructor
public class FinancialAnalyticsController {
    private final FinancialAnalyticsService analytics;

    @GetMapping("/dashboard")
    public Dashboard dashboard(@AuthenticationPrincipal UserDetails user, @ModelAttribute Filter filter) {
        return analytics.dashboard(user.getUsername(), filter);
    }

    @GetMapping("/dashboard-budget")
    public DashboardBudget dashboardBudget(@AuthenticationPrincipal CustomUserDetails user,
                                           @RequestParam String currency) {
        return analytics.dashboardBudget(user.getId(), currency);
    }

    @GetMapping("/categories")
    public Categories categories(@AuthenticationPrincipal UserDetails user, @ModelAttribute Filter filter) {
        return analytics.categories(user.getUsername(), filter);
    }

    @GetMapping("/trends")
    public Trends trends(@AuthenticationPrincipal UserDetails user, @ModelAttribute Filter filter,
                         @RequestParam(defaultValue = "12") int months) {
        return analytics.trends(user.getUsername(), filter, months);
    }

    @GetMapping("/cashflow")
    public Cashflow cashflow(@AuthenticationPrincipal UserDetails user, @ModelAttribute Filter filter,
                             @RequestParam(defaultValue = "month") String period) {
        return analytics.cashflow(user.getUsername(), filter, period);
    }

    @GetMapping("/comparison")
    public Comparison comparison(@AuthenticationPrincipal UserDetails user, @ModelAttribute Filter filter,
                                 @RequestParam(defaultValue = "6") int months,
                                 @RequestParam(defaultValue = "EXPENSE") CategoryType type) {
        return analytics.comparison(user.getUsername(), filter, months, type);
    }

    @GetMapping("/top-expenses")
    public Ranking topExpenses(@AuthenticationPrincipal UserDetails user, @ModelAttribute Filter filter,
                               @RequestParam(defaultValue = "month") String period,
                               @RequestParam(defaultValue = "desc") String mode) {
        return analytics.topExpenses(user.getUsername(), filter, period, mode);
    }
}
