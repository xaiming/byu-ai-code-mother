package com.xmz.byuaicodemother.ai;

import com.xmz.byuaicodemother.ai.model.HtmlCodeResult;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest
class AiCodeGeneratorServiceTest {
    @Resource
    private AiCodeGeneratorService aiCodeGeneratorService;

    @Test
    void generate() {
        HtmlCodeResult result = aiCodeGeneratorService.generateHtmlCode("帮我写一个登录页面不超过20行代码");
        Assertions.assertNotNull(result);
    }
    @Test
    void generate1() {
        MultiFileCodeResult result = aiCodeGeneratorService.generateMultiFileCode("帮我写一个登录页面代码不超过20行");
        Assertions.assertNotNull(result);
    }
}