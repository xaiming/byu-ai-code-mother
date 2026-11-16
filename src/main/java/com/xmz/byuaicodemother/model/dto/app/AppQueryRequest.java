package com.xmz.byuaicodemother.model.dto.app;

import com.xmz.byuaicodemother.common.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serializable;

/**
 * 应用查询请求，支持除时间外的所有字段。
 * 用户列表接口仅使用名称、分页和排序参数。
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AppQueryRequest extends PageRequest implements Serializable {

    private Long id;

    private String appName;

    private String cover;

    private String initPrompt;

    private String codeGenType;

    private String deployKey;

    private Integer priority;

    private Long userId;

    /**
     * 是否删除：0 / 1，管理员可显式查询已删除的应用。
     */
    private Integer isDelete;

    private static final long serialVersionUID = 1L;
}
