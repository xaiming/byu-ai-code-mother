package com.xmz.byuaicodemother.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.dto.user.UserAddRequest;
import com.xmz.byuaicodemother.model.dto.user.UserLoginRequest;
import com.xmz.byuaicodemother.model.dto.user.UserQueryRequest;
import com.xmz.byuaicodemother.model.dto.user.UserRegisterRequest;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.mapper.UserMapper;
import com.xmz.byuaicodemother.model.enums.UserRoleEnum;

import com.xmz.byuaicodemother.model.vo.LoginUserVO;
import com.xmz.byuaicodemother.model.vo.UserVO;
import com.xmz.byuaicodemother.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static com.xmz.byuaicodemother.exception.ErrorCode.PARAMS_ERROR;

/**
 * 用户 服务层实现。
 *
 * @author ll
 * @since 2026-11-14
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User>  implements UserService{
    /**
     * 用户注册
     * @param userRegisterRequest
     * @return
     */
    @Override
    public long userRegister(UserRegisterRequest userRegisterRequest) {
        String userAccount = userRegisterRequest.getUserAccount();
        String userPassword = userRegisterRequest.getUserPassword();
        String checkPassword = userRegisterRequest.getCheckPassword();
        if(StrUtil.hasBlank(userAccount, userPassword, checkPassword))
        {
            throw new BusinessException(PARAMS_ERROR, "参数不能为空");
        }
        if(!userPassword.equals(checkPassword))
        {
            throw new BusinessException(PARAMS_ERROR, "密码不一致");
        }
        if(userAccount.length() < 4)
        {
            throw new BusinessException(PARAMS_ERROR, "账号长度不能小于4");
        }

        if(userPassword.length() < 8)
        {
            throw new BusinessException(PARAMS_ERROR, "密码长度不能小于6");
        }
        QueryWrapper queryWrapper = new QueryWrapper();
        queryWrapper.eq("userAccount", userAccount);
        long count = this.mapper.selectCountByQuery(queryWrapper);
        if(count > 0)
        {
            throw new BusinessException(PARAMS_ERROR, "账号已存在");
        }
        //加密
        String encryptedPassword = getEncryptPassword(userPassword);
        User user = new User();
        user.setUserAccount(userAccount);
        user.setUserPassword(encryptedPassword);
        user.setUserName("无名");
        user.setUserRole(UserRoleEnum.USER.getValue());
        boolean saveResult = this.save(user);
        if (!saveResult)
        {
            throw new BusinessException(PARAMS_ERROR, "注册失败");
        }
        return user.getId();
    }
    /**
     * 获取加密密码
     * @param userPassword
     * @return
     */
    @Override
    public String getEncryptPassword(String userPassword) {
        // 盐值，混淆密码
        final String SALT = "byu";
        return DigestUtils.md5DigestAsHex((SALT + userPassword).getBytes());
    }
    /**
     * 用户登录
     * @param userLoginRequest
     * @param request
     * @return
     */
    @Override
    public LoginUserVO userLogin(UserLoginRequest userLoginRequest, HttpServletRequest request) {

        String userAccount = userLoginRequest.getUserAccount();
        String userPassword = userLoginRequest.getUserPassword();
        if(userAccount.length() < 4){
            throw new BusinessException(PARAMS_ERROR, "账号长度不能小于4");
        }
        if(userPassword.length() < 8){
            throw new BusinessException(PARAMS_ERROR, "密码错误");
        }
        QueryWrapper queryWrapper = new QueryWrapper();
        queryWrapper.eq("userAccount", userAccount);
        queryWrapper.eq("userPassword", getEncryptPassword(userPassword));
        User user = this.mapper.selectOneByQuery(queryWrapper);
        if (user == null) {
            throw new BusinessException(PARAMS_ERROR, "账号或密码错误");
        }
        request.getSession().setAttribute(UserConstant.USER_LOGIN_STATE, user);
        log.info("登录成功, userId={}", user.getId());
        return getUserLoginVO(user);
    }
    /**
     * 获取用户登录信息
     * @param user
     * @return
     */
    @Override
    public LoginUserVO getUserLoginVO(User user) {
        if(user == null){
            throw new BusinessException(PARAMS_ERROR, "用户不存在");
        }
        LoginUserVO userLoginVo = new LoginUserVO();
        BeanUtil.copyProperties(user, userLoginVo);
        return userLoginVo;
    }

    /**
     * 获取当前登录用户
     * @param request
     * @return
     */
    @Override
    public User getLoginUser(HttpServletRequest request) {
        Object attribute = request.getSession().getAttribute(UserConstant.USER_LOGIN_STATE);
        User currentUser = (User) attribute;
        if(currentUser==null||currentUser.getId()==null){
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR, "用户未登录");
        }
        // Session 只用于确认登录身份，资料和角色以数据库中的最新记录为准。
        User latestUser = this.getById(currentUser.getId());
        if (latestUser == null || Integer.valueOf(1).equals(latestUser.getIsDelete())) {
            request.getSession().removeAttribute(UserConstant.USER_LOGIN_STATE);
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR, "登录已失效，请重新登录");
        }
        request.getSession().setAttribute(UserConstant.USER_LOGIN_STATE, latestUser);
        return latestUser;

    }
    /**
     * 用户退出登录
     * @param request
     * @return
     */
    @Override
    public boolean userLogout(HttpServletRequest request) {
        Object attribute = request.getSession().getAttribute(UserConstant.USER_LOGIN_STATE);
        User currentUser = (User) attribute;
        if(currentUser==null||currentUser.getId()==null){
            throw new BusinessException(PARAMS_ERROR, "用户未登录");
        }
        request.getSession().removeAttribute(UserConstant.USER_LOGIN_STATE);
        return true;
    }
    @Override
    public UserVO getUserVO(User user) {
        if (user == null) {
            return null;
        }
        UserVO userVO = new UserVO();
        BeanUtil.copyProperties(user, userVO);
        return userVO;
    }

    @Override
    public List<UserVO> getUserVOList(List<User> userList) {
        if (CollUtil.isEmpty(userList)) {
            return new ArrayList<>();
        }
        return userList.stream().map(this::getUserVO).collect(Collectors.toList());
    }
    @Override
    public QueryWrapper getQueryWrapper(UserQueryRequest userQueryRequest) {
        if (userQueryRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请求参数为空");
        }
        Long id = userQueryRequest.getId();
        String userAccount = userQueryRequest.getUserAccount();
        String userName = userQueryRequest.getUserName();
        String userProfile = userQueryRequest.getUserProfile();
        String userRole = userQueryRequest.getUserRole();
        String sortField = userQueryRequest.getSortField();
        String sortOrder = userQueryRequest.getSortOrder();
        return QueryWrapper.create()
                .eq("id", id)
                .eq("userRole", userRole)
                .like("userAccount", userAccount)
                .like("userName", userName)
                .like("userProfile", userProfile)
                .orderBy(sortField, "ascend".equals(sortOrder));
    }



}
