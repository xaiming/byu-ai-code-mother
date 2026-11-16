package com.xmz.byuaicodemother.model.vo;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 应用部署结果。
 */
@Data
public class AppDeployVO implements Serializable {

    private Long appId;

    private String deployKey;

    private String deployUrl;

    private LocalDateTime deployedTime;

    private static final long serialVersionUID = 1L;
}
