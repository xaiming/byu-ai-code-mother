package com.xmz.byuaicodemother.service.impl;

import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.mapper.AppMapper;
import com.xmz.byuaicodemother.service.AppService;
import org.springframework.stereotype.Service;

/**
 * 应用 服务层实现。
 *
 * @author ll
 * @since 2026-11-16
 */
@Service
public class AppServiceImpl extends ServiceImpl<AppMapper, App>  implements AppService{

}
