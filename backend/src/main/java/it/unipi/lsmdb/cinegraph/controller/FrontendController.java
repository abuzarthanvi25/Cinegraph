package it.unipi.lsmdb.cinegraph.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class FrontendController {
    @GetMapping({"/movies/{id}","/people","/people/{id}","/login","/register","/for-you","/account",
        "/insights","/talent","/admin","/admin/movies/{id}","/admin/operations"})
    public String frontend() { return "forward:/index.html"; }
}
