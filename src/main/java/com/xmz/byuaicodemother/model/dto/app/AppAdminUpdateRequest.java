package com.xmz.byuaicodemother.model.dto.app;

import lombok.Data;

import java.io.Serializable;

/**
 * 管理员修改应用请求，未传入的字段保持原值。
 */
@Data
public class AppAdminUpdateRequest implements Serializable {

    private Long id;

    private String appName;

    private String cover;

    private Integer priority;

    private static final long serialVersionUID = 1L;
}
