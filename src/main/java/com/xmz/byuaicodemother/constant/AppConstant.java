package com.xmz.byuaicodemother.constant;

/**
 * 应用常量。
 */
public interface AppConstant {

    /**
     * 应用生成代码的根目录。
     */
    String CODE_OUTPUT_ROOT_DIR = System.getProperty("user.dir") + "/tmp/code_output";

    int DEFAULT_PRIORITY = 0;

    /**
     * 精选应用的优先级，由管理员设置。
     */
    int GOOD_APP_PRIORITY = 99;

    int MAX_PAGE_SIZE = 20;
}
