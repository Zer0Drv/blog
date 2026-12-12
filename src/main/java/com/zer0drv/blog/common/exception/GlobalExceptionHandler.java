package com.zer0drv.blog.common.exception;

import com.zer0drv.blog.common.response.Result;
import com.zer0drv.blog.common.response.StatusCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * @author Yoruhaki
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public Result<Void> businessException(BusinessException e) {
        return Result.fail(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> methodArgumentNotValidException(MethodArgumentNotValidException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = fieldError == null ? StatusCode.PARAM_INVALID.getMessage()
                : fieldError.getField() + ": " + fieldError.getDefaultMessage();
        return Result.fail(StatusCode.PARAM_INVALID.getCode(), message);
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, HttpMessageNotReadableException.class})
    public Result<Void> badRequest(Exception e) {
        return Result.fail(StatusCode.PARAM_INVALID.getCode(), StatusCode.PARAM_INVALID.getMessage());
    }

    /**
     * 路径/查询参数类型不匹配（如 /articles/abc）与 multipart 缺 part：客户端错误，按 400 语义返回
     */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestPartException.class})
    public Result<Void> badRequestTypeMismatch(Exception e) {
        return Result.fail(StatusCode.PARAM_INVALID.getCode(), StatusCode.PARAM_INVALID.getMessage());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public Result<Void> noResourceFoundException(NoResourceFoundException e) {
        return Result.fail(StatusCode.NO_RESOURCE_FOUND);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Result<Void> httpRequestMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        return Result.fail(StatusCode.HTTP_REQUEST_METHOD_NOT_SUPPORTED);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<Void> maxUploadSizeExceededException(MaxUploadSizeExceededException e) {
        return Result.fail(StatusCode.FILE_TOO_LARGE);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public Result<Void> accessDeniedException(AccessDeniedException e) {
        return Result.fail("40300", "没有访问权限");
    }

    @ExceptionHandler(AuthenticationException.class)
    public Result<Void> authenticationException(AuthenticationException e) {
        // #6-3：不再透传 e.getMessage()（防信息泄露），统一模糊文案，细节仅落日志
        log.warn("认证异常：{} - {}", e.getClass().getSimpleName(), e.getMessage());
        return Result.fail("40100", "认证失败，请重新登录");
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public Result<Void> duplicateKeyException() {
        return Result.fail(StatusCode.DUPLICATE_RECORD);
    }

    @ExceptionHandler(Exception.class)
    public Result<Void> exception(Exception e) {
        log.error("未捕获异常", e);
        return Result.fail(StatusCode.INTERNAL_SERVER_ERROR);
    }
}
