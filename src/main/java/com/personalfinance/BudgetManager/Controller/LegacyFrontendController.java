package com.personalfinance.BudgetManager.Controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Stare zakładki w przeglądarce prowadzą do aktualnego interfejsu. */
@Controller
public class LegacyFrontendController {
    @GetMapping({"/indexClaude.html", "/index-stary.html"})
    public String currentFrontend() {
        return "redirect:/index.html";
    }
}
