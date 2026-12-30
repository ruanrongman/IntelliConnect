/**
 * Copyright © 2023-2030 The ruanrongman Authors
 *
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package top.rslly.iot.config;

import com.alibaba.fastjson.JSONObject;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.ExceptionTranslationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import top.rslly.iot.controllers.open.OpenApiExceptionHandler;
import top.rslly.iot.services.open.*;
import top.rslly.iot.utility.result.ResultTool;

@Configuration
@Slf4j
public class OpenApiSecurityConfig {
  // Device vision is the only HTTP capability of a device token. User JWTs use the normal chain.
  @Bean
  @Order(3)
  SecurityFilterChain deviceVision(HttpSecurity http,
      top.rslly.iot.services.agent.DeviceTokenService tokens) throws Exception {
    return http.securityMatcher(req -> "POST".equals(req.getMethod())
        && (req.getContextPath() + "/api/v2/vision/explain").equals(req.getRequestURI())
        && req.getHeader("Authorization") != null
        && req.getHeader("Authorization").matches("(Bearer )?ic_dt_.*"))
        .csrf(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a.anyRequest().authenticated())
        .addFilterBefore(new OncePerRequestFilter() {
          @Override
          protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
              FilterChain chain) throws ServletException, IOException {
            res.setHeader("Cache-Control", "no-store");
            top.rslly.iot.models.OtaXiaozhiEntity device;
            try {
              device = tokens.resolve(req.getHeader("Authorization")).orElse(null);
            } catch (DataAccessException e) {
              reject(res, 503);
              return;
            }
            if (device == null) {
              reject(res, 401);
              return;
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                device.getDeviceId(), null, java.util.List.of()));
            SecurityContextHolder.setContext(context);
            try {
              chain.doFilter(req, res);
            } finally {
              SecurityContextHolder.clearContext();
            }
          }
        }, ExceptionTranslationFilter.class)
        .build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain openChain(HttpSecurity http, OpenAccessService access, OpenQuotaService quota)
      throws Exception {
    return http.securityMatcher("/open/v1/**")
        .csrf(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(e -> e.accessDeniedHandler((req, res, ex) -> reject(res, 403)))
        .authorizeHttpRequests(
            a -> a.requestMatchers(HttpMethod.POST, "/open/v1/activate").permitAll()
                .anyRequest().authenticated())
        .addFilterBefore(new OncePerRequestFilter() {
          @Override
          protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
              FilterChain chain)
              throws ServletException, IOException {
            res.setHeader("Cache-Control", "no-store");
            if ("POST".equals(req.getMethod())
                && (req.getContextPath() + "/open/v1/activate").equals(req.getRequestURI())) {
              try {
                if (!quota.takeActivation(req.getRemoteAddr())) {
                  reject(res, 429);
                  return;
                }
              } catch (DataAccessException e) {
                reject(res, 503);
                return;
              }
              chain.doFilter(req, res);
              return;
            }
            OpenIdentity actor;
            try {
              actor = access.authenticate(req.getHeader("Authorization")).orElse(null);
              if (actor == null) {
                reject(res, 401);
                return;
              }
              if (!quota.take(actor)) {
                reject(res, 429);
                return;
              }
            } catch (DataAccessException e) {
              reject(res, 503);
              return;
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null,
                actor.scopes().stream().map(SimpleGrantedAuthority::new).toList()));
            SecurityContextHolder.setContext(context);
            long start = System.nanoTime();
            boolean finished = false;
            try {
              chain.doFilter(req, res);
              finished = true;
            } finally {
              SecurityContextHolder.clearContext();
              Object route = req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
              try {
                access.log(actor, req.getMethod(), route == null ? "unmapped" : route.toString(),
                    finished ? res.getStatus() : 500,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
              } catch (DataAccessException e) {
                log.warn("Open API audit unavailable for key {}", actor.keyId());
              }
            }
          }
        }, ExceptionTranslationFilter.class).build();
  }

  private static void reject(HttpServletResponse res, int status) throws IOException {
    res.setStatus(status);
    res.setCharacterEncoding("UTF-8");
    res.setContentType("application/json;charset=UTF-8");
    res.getWriter()
        .write(JSONObject.toJSONString(ResultTool.fail(OpenApiExceptionHandler.mapStatus(status))));
  }
}
