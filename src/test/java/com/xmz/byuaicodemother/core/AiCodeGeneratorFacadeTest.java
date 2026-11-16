package com.xmz.byuaicodemother.core;

import cn.hutool.core.util.IdUtil;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import reactor.core.publisher.Flux;

import javax.swing.*;
import java.io.File;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest
class AiCodeGeneratorFacadeTest {
    @Resource
    private AiCodeGeneratorFacade aiCodeGeneratorFacade;
    @Test
    void generate2() throws  Exception{
        File file = aiCodeGeneratorFacade.generateAndSaveCode("生成一个樱花主题的个人展示页面代码不超过200行", CodeGenTypeEnum.MULTI_FILE, IdUtil.getSnowflakeNextId());
        Assertions.assertNotNull(file);

    }
    @Test
    void generate3() throws  Exception{
        File file = aiCodeGeneratorFacade.generateAndSaveCode("生成一个樱花主题个人展示页面代码不超过100行", CodeGenTypeEnum.HTML, IdUtil.getSnowflakeNextId());
        Assertions.assertNotNull(file);
    }
    @Test
    void generate4() throws  Exception{
        Flux<String> result = aiCodeGeneratorFacade.
                generateAndSaveCodeStream("帮我写一个登录页面代码不超过20行", CodeGenTypeEnum.MULTI_FILE, IdUtil.getSnowflakeNextId());
        List<String> block = result.collectList().block();
        Assertions.assertNotNull(block);
               String codeblock = String.join("",block);
               Assertions.assertNotNull(codeblock);
        System.out.println(codeblock);
    }
    @Test
    void generate5() throws  Exception{

        Flux<String> result = aiCodeGeneratorFacade.generateAndSaveCodeStream("生成一个橘子主题个人展示页面，要有图片悬浮功能页面切换，滚动轮播功能", CodeGenTypeEnum.MULTI_FILE, IdUtil.getSnowflakeNextId());
        Assertions.assertNotNull(result);
        List<String> block = result.collectList().block();
        Assertions.assertNotNull(block);
        String codeblock = String.join("",block);
        Assertions.assertNotNull(codeblock);
        System.out.println(codeblock);

    }
}
