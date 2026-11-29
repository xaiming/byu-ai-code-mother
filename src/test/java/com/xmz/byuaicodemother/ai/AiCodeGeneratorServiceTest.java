package com.xmz.byuaicodemother.ai;

import com.xmz.byuaicodemother.ai.model.HtmlCodeResult;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.core.AiCodeGeneratorFacade;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest
class AiCodeGeneratorServiceTest {
    @Resource
    private AiCodeGeneratorService aiCodeGeneratorService;
    @Resource
    private AiCodeGeneratorFacade aiCodeGeneratorFacade;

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

    @Test
    void generateMultiFileCodeStream() {
        Flux<String> flux = aiCodeGeneratorService.generateMultiFileCodeStream("生成一个香蕉主题个人展示页面，要有图片悬浮功能页面切换，滚动轮播功能");
        List<String> block = flux.collectList().block();
        Assertions.assertNotNull(flux);
        String join = String.join("", block);
        Assertions.assertNotNull(join);
        System.out.println(join);
    }
    @Test
    void generateVueProjectCodeStream() {
        Flux<String> codeStream = aiCodeGeneratorFacade.generateAndSaveCodeStream(
                "简单的任务记录网站，总代码量不超过 200 行",
                CodeGenTypeEnum.VUE_PROJECT, 1L);
        // 阻塞等待所有数据收集完成
        List<String> result = codeStream.collectList().block();
        // 验证结果
        Assertions.assertNotNull(result);
        String completeContent = String.join("", result);
        Assertions.assertNotNull(completeContent);
    }

}