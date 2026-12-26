package com.tamakara.bakabooru.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Forwards non-API frontend SPA routes to index.html when static assets are bundled in the JAR.
 */
@Controller
public class SpaForwardController {

    @RequestMapping(value = {"/gallery", "/models", "/settings", "/login", "/boot"})
    public String forward() {
        return "forward:/index.html";
    }
}
