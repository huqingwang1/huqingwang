package com.logistics.express.controller;

import com.logistics.express.model.Trace;
import com.logistics.express.service.ExpressService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/express")
public class ExpressController {

    private final ExpressService expressService;

    public ExpressController(ExpressService expressService) {
        this.expressService = expressService;
    }

    @GetMapping("/track")
    public Trace track(@RequestParam String no) {
        return expressService.track(no);
    }
}
