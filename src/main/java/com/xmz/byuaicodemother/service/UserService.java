package com.xmz.byuaicodemother.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.xmz.byuaicodemother.model.dto.user.UserAddRequest;
import com.xmz.byuaicodemother.model.dto.user.UserLoginRequest;
import com.xmz.byuaicodemother.model.dto.user.UserQueryRequest;
import com.xmz.byuaicodemother.model.dto.user.UserRegisterRequest;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.vo.LoginUserVO;
import com.xmz.byuaicodemother.model.vo.UserVO;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 用户 服务层。
 *
 * @author ll
 * @since 2026-11-14
 */
public interface UserService extends IService<User> {
    /**
     * 用户注册
     */
    long  userRegister(UserRegisterRequest userRegisterRequest);
    /**
     * 获取加密密码
     */
    String getEncryptPassword(String userPassword);
    /**
     * 用户登录
     */
    LoginUserVO userLogin(UserLoginRequest userLoginRequest, HttpServletRequest request);
    /**
     * 返回用户登录信息VO
     */
    LoginUserVO getUserLoginVO(User user);
    /**
     * 获取当前登录用户
     */
    User getLoginUser(HttpServletRequest request);

    LoginUserVO updateMyProfile(String userName, String userProfile, MultipartFile avatar, HttpServletRequest request);
    /**
     * 用户注销
     */

    boolean userLogout(HttpServletRequest request);

    UserVO getUserVO(User user);

    List<UserVO> getUserVOList(List<User> userList);

    QueryWrapper getQueryWrapper(UserQueryRequest userQueryRequest);


}
