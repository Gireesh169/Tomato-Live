package com.tomatolive.modules.auth.security;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final RestSecurityExceptionHandler securityExceptionHandler;

    public JwtAuthenticationFilter(
            JwtService jwtService,
            UserRepository userRepository,
            RestSecurityExceptionHandler securityExceptionHandler) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.securityExceptionHandler = securityExceptionHandler;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawToken = header.substring(BEARER_PREFIX.length()).trim();
        if (rawToken.isEmpty()) {
            securityExceptionHandler.writeError(request, response, HttpStatus.UNAUTHORIZED,
                    ApiErrorCode.INVALID_TOKEN, "Bearer token must not be empty");
            return;
        }

        try {
            JwtService.AccessTokenClaims claims = jwtService.parseAndValidateAccessToken(rawToken);
            Optional<User> maybeUser = userRepository.findById(claims.userId());
            if (maybeUser.isEmpty()) {
                securityExceptionHandler.writeError(request, response, HttpStatus.UNAUTHORIZED,
                        ApiErrorCode.INVALID_TOKEN, "Account associated with token no longer exists");
                return;
            }

            User user = maybeUser.get();
            if (!user.isEnabled()) {
                securityExceptionHandler.writeError(request, response, HttpStatus.FORBIDDEN,
                        ApiErrorCode.ACCOUNT_DISABLED, "Account is disabled");
                return;
            }

            AuthenticatedUser principal = AuthenticatedUser.from(user);
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        } catch (AppException ex) {
            SecurityContextHolder.clearContext();
            securityExceptionHandler.writeError(request, response, ex.getStatus(), ex.getCode(), ex.getMessage());
            return;
        }

        filterChain.doFilter(request, response);
    }
}
