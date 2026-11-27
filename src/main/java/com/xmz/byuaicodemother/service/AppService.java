package com.xmz.byuaicodemother.service;

import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.xmz.byuaicodemother.model.dto.app.AppAddRequest;
import com.xmz.byuaicodemother.model.dto.app.AppAdminUpdateRequest;
import com.xmz.byuaicodemother.model.dto.app.AppQueryRequest;
import com.xmz.byuaicodemother.model.dto.app.AppUpdateRequest;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.vo.AppVO;
import com.xmz.byuaicodemother.model.vo.AppDeployVO;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 应用 服务层。
 *
 * @author ll
 * @since 2026-11-16
 */
public interface AppService extends IService<App> {

    /**
     * 创建应用，创建者取自当前登录用户。
     */
    long addApp(AppAddRequest appAddRequest, User loginUser);

    /**
     * 与应用对话并流式生成代码，未传消息时使用应用的初始化提示词。
     */
    default Flux<String> chatToGenCode(Long appId, String message, User loginUser) {
        return chatToGenCode(appId, message, loginUser, () -> {});
    }

    Flux<String> chatToGenCode(Long appId, String message, User loginUser, Runnable onChatReply);

    /**
     * 部署自己的应用，发布成功后返回稳定的站点访问地址。
     */
    AppDeployVO deployApp(Long appId, User loginUser);

    /**
     * 修改自己的应用，仅支持名称。
     */
    boolean updateApp(AppUpdateRequest appUpdateRequest, User loginUser);

    /**
     * 删除自己的应用。
     */
    boolean deleteApp(Long id, User loginUser);

    AppVO getAppVOById(Long id);

    /**
     * 分页查询自己的应用，限制查询范围和每页数量。
     */
    Page<AppVO> listMyAppVOByPage(AppQueryRequest appQueryRequest, User loginUser);

    /**
     * 分页查询精选应用，限制查询范围和每页数量。
     */
    Page<AppVO> listGoodAppVOByPage(AppQueryRequest appQueryRequest);

    boolean updateAppByAdmin(AppAdminUpdateRequest appAdminUpdateRequest, User loginUser);

    boolean deleteAppByAdmin(Long id, User loginUser);

    App getAppById(Long id, User loginUser);

    QueryWrapper getQueryWrapper(AppQueryRequest appQueryRequest);

    /**
     * 管理员分页查询，可通过 isDelete 查询已删除数据。
     */
    Page<App> listAppByPage(AppQueryRequest appQueryRequest, User loginUser);

    AppVO getAppVO(App app);

    List<AppVO> getAppVOList(List<App> appList);
}
