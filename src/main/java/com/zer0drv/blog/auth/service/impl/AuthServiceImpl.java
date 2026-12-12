package com.zer0drv.blog.auth.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zer0drv.blog.auth.dto.ChangePasswordDTO;
import com.zer0drv.blog.auth.dto.PasswordResetDTO;
import com.zer0drv.blog.auth.dto.RegisterDTO;
import com.zer0drv.blog.auth.dto.UserLoginDTO;
import com.zer0drv.blog.auth.oauth2.OAuthCodeStore;
import com.zer0drv.blog.auth.service.AuthService;
import com.zer0drv.blog.auth.service.EmailCodeService;
import com.zer0drv.blog.auth.service.TokenService;
import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import com.zer0drv.blog.common.util.JwtSubjects;
import com.zer0drv.blog.user.bo.SecurityUser;
import com.zer0drv.blog.user.domain.User;
import com.zer0drv.blog.user.enums.UserRole;
import com.zer0drv.blog.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * @author Yoruhaki
 */
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final AuthenticationManager authenticationManager;
    private final TokenService tokenService;
    private final OAuthCodeStore oauthCodes;
    private final UserService userService;
    private final EmailCodeService emailCodeService;
    private final PasswordEncoder passwordEncoder;
    private final com.zer0drv.blog.auth.service.TotpService totpService;

    @Override
    public Map<String, String> userLogin(UserLoginDTO dto) {
        Authentication authenticate;
        try {
            authenticate = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(
                            dto.getUsername(), dto.getPassword()));
        } catch (DisabledException e) {
            throw new BusinessException(StatusCode.USER_BANNED);
        } catch (BadCredentialsException e) {
            throw new BusinessException(StatusCode.USER_PASSWORD_ERROR);
        }
        SecurityUser principal = (SecurityUser) authenticate.getPrincipal();
        if (Objects.isNull(principal)) {
            throw new BusinessException(StatusCode.USER_NOT_EXIST);
        }
        return totpService.primary(principal.getId(), principal.getPassword());
    }

    @Override
    @Transactional
    public Map<String, String> register(RegisterDTO dto) {
        if (!emailCodeService.verify(EmailCodeService.SCENE_REGISTER, dto.getEmail(), dto.getCode())) {
            throw new BusinessException(StatusCode.EMAIL_CODE_INVALID);
        }
        long usernameCount = userService.count(Wrappers.lambdaQuery(User.class)
                .eq(User::getUsername, dto.getUsername()));
        if (usernameCount > 0) {
            throw new BusinessException(StatusCode.USERNAME_EXISTS);
        }
        long emailCount = userService.count(Wrappers.lambdaQuery(User.class)
                .eq(User::getEmail, dto.getEmail()));
        if (emailCount > 0) {
            throw new BusinessException(StatusCode.EMAIL_EXISTS);
        }
        User user = new User();
        user.setUsername(dto.getUsername());
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setEmail(dto.getEmail());
        user.setNickname(Objects.isNull(dto.getNickname()) || dto.getNickname().isBlank()
                ? dto.getUsername() : dto.getNickname());
        user.setRole(UserRole.USER.name());
        user.setStatus((short) 0);
        createUser(user);
        String token = tokenService.generateToken(user.getId(), List.of("ROLE_" + UserRole.USER.name()));
        return Map.of("access_token", token, "token_type", "Bearer");
    }

    @Override
    public String userLogout(Jwt jwt) {
        String jti = jwt.getId();
        Instant expiresAt = jwt.getExpiresAt();
        tokenService.blackToken(jti, expiresAt);
        return "success";
    }

    @Override
    public User getProfile(Jwt jwt) {
        Long userId = JwtSubjects.userIdOf(jwt);
        User user = userService.getById(userId);
        if (Objects.isNull(user)) {
            throw new BusinessException(StatusCode.USER_NOT_EXIST_OR_DELETED);
        }
        return user;
    }

    @Override
    @Transactional
    public void changePassword(Jwt jwt, ChangePasswordDTO dto) {
        Long userId = JwtSubjects.userIdOf(jwt);
        User user = userService.getById(userId);
        if (Objects.isNull(user)) {
            throw new BusinessException(StatusCode.USER_NOT_EXIST);
        }
        if (!passwordEncoder.matches(dto.getOldPassword(), user.getPassword())) {
            throw new BusinessException(StatusCode.PASSWORD_NOT_MATCH);
        }
        replacePassword(user, dto.getNewPassword());
    }

    @Override
    @Transactional
    public void setInitialPassword(Jwt jwt, String newPassword) {
        Long userId = JwtSubjects.userIdOf(jwt);
        if (!oauthCodes.consumeRecentLogin(jwt.getTokenValue())) {
            throw new BusinessException(StatusCode.OAUTH_CODE_INVALID);
        }
        // 单条条件更新，避免覆盖另一个会话刚设置的密码。
        boolean updated = userService.update(Wrappers.lambdaUpdate(User.class)
                .eq(User::getId, userId).eq(User::getStatus, 0).eq(User::getDeleted, 0)
                .isNotNull(User::getGithubId).eq(User::getPassword, "")
                .set(User::getPassword, passwordEncoder.encode(newPassword)));
        if (!updated) throw new BusinessException(StatusCode.OAUTH_CODE_INVALID);
        tokenService.blackUserTokens(userId);
    }

    @Override
    public void sendPasswordResetCode(String email) {
        // 已注册、未注册及冷却期间均返回同一成功提示。发信异步执行，SMTP 状态不影响响应。
        if (!emailCodeService.reserveReset(email)) return;
        if (userService.count(Wrappers.lambdaQuery(User.class).eq(User::getEmail, email)) > 0
                && !email.toLowerCase(Locale.ROOT).endsWith("@oauth.local")) {
            emailCodeService.sendReservedReset(email);
        }
    }

    @Override
    @Transactional
    public void resetPassword(PasswordResetDTO dto) {
        if (!emailCodeService.verify(EmailCodeService.SCENE_RESET, dto.getEmail(), dto.getCode())) {
            throw new BusinessException(StatusCode.EMAIL_CODE_INVALID);
        }
        User user = userService.getOne(Wrappers.lambdaQuery(User.class)
                .eq(User::getEmail, dto.getEmail()));
        if (Objects.isNull(user)) {
            throw new BusinessException(StatusCode.EMAIL_NOT_REGISTERED);
        }
        // OAuth 占位账号（password=''）重置后即开通密码登录——预期行为（SPEC-M7）
        replacePassword(user, dto.getNewPassword());
    }

    private void replacePassword(User user, String newPassword) {
        // 仅修改密码，不回写查询时的角色、状态等快照。并发改密时只有第一次更新能成功。
        User change = new User();
        change.setPassword(passwordEncoder.encode(newPassword));
        boolean updated = userService.update(change, Wrappers.lambdaUpdate(User.class)
                .eq(User::getId, user.getId()).eq(User::getPassword, user.getPassword()).eq(User::getDeleted, 0));
        if (!updated) throw new BusinessException(StatusCode.USER_UPDATE_FAILED);
        tokenService.blackUserTokens(user.getId());
    }

    @Override
    @Transactional
    public Map<String, String> loginByGithub(Long githubId, String login, String name, String avatarUrl, String email) {
        if (Objects.isNull(githubId)) {
            throw new BusinessException(StatusCode.OAUTH_USER_INFO_INVALID);
        }
        User user = userService.getOne(Wrappers.lambdaQuery(User.class)
                .eq(User::getGithubId, githubId));
        if (Objects.nonNull(user)) {
            // 已绑定：与密码登录同规则校验封禁
            if (Objects.nonNull(user.getStatus()) && user.getStatus() == 1) {
                throw new BusinessException(StatusCode.USER_BANNED);
            }
        } else {
            // 邮箱相同不能证明拥有本地账号，回调不得修改任何既有绑定。
            if (email != null && !email.isBlank()
                    && userService.getOne(Wrappers.lambdaQuery(User.class).eq(User::getEmail, email)) != null) {
                throw new BusinessException(StatusCode.EMAIL_EXISTS);
            }
            // 未绑定：自动注册。username 撞唯一索引时追加 githubId 兜底
            user = new User();
            String username = "gh_" + (Objects.isNull(login) || login.isBlank() ? "user" : login);
            long usernameCount = userService.count(Wrappers.lambdaQuery(User.class)
                    .eq(User::getUsername, username));
            if (usernameCount > 0) {
                username = username + "_" + githubId;
            }
            user.setUsername(username);
            // password 留空串：BCrypt 永不匹配，该账号只能走 OAuth 登录
            user.setPassword("");
            // GitHub 用户隐藏邮箱时 email 为 null，用占位邮箱满足 uk_email 唯一约束
            user.setEmail(Objects.isNull(email) || email.isBlank()
                    ? "gh_" + githubId + "@oauth.local" : email);
            user.setNickname(Objects.isNull(name) || name.isBlank()
                    ? (Objects.isNull(login) ? username : login) : name);
            user.setAvatar(Objects.isNull(avatarUrl) ? "" : avatarUrl);
            user.setGithubId(githubId);
            user.setRole(UserRole.USER.name());
            user.setStatus((short) 0);
            createUser(user);
        }
        return totpService.primary(user.getId(), null);
    }

    private void createUser(User user) {
        try {
            if (!userService.save(user)) throw new BusinessException(StatusCode.USER_CREATE_FAILED);
        } catch (DuplicateKeyException e) {
            // 并发注册时以唯一索引为准，不回传数据库错误或冲突字段。
            throw new BusinessException(StatusCode.USER_CREATE_FAILED);
        }
    }
}
