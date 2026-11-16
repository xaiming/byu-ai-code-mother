package com.xmz.byuaicodemother.config;

import com.xmz.byuaicodemother.constant.AppConstant;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 应用部署配置，访问域名与磁盘目录分别配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.deployment")
public class AppDeploymentProperties {

    private Path sourceRoot = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR);

    private Path publishRoot = Path.of(System.getProperty("user.dir"), "tmp", "code_deploy");

    private String baseUrl = "http://127.0.0.1:8081";
}
