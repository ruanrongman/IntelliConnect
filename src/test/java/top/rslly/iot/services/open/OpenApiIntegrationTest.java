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
package top.rslly.iot.services.open;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.fasterxml.jackson.databind.*;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.*;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import top.rslly.iot.config.*;
import top.rslly.iot.controllers.ApiApplicationController;
import top.rslly.iot.controllers.open.OpenApiController;
import top.rslly.iot.controllers.open.OpenApiExceptionHandler;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.services.*;
import top.rslly.iot.services.agent.*;
import top.rslly.iot.services.iot.OtaServiceImpl;
import top.rslly.iot.utility.*;
import top.rslly.iot.utility.ai.tools.*;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

@SpringJUnitWebConfig(OpenApiIntegrationTest.Config.class)
@TestPropertySource(
    properties = {"product-limit=2", "ota.bin.path=${java.io.tmpdir}/",
        "ota.bin.url=https://example.invalid/",
        "ota.xiaozhi.baseurl=https://example.invalid", "ota.xiaozhi.version=1",
        "ota.xiaozhi.control-url=test",
        "jwt.secret=test-only-test-only-test-only-test-only-test-only-test-only-test-only"})
class OpenApiIntegrationTest {
  @Configuration
  @EnableWebMvc
  @EnableTransactionManagement(proxyTargetClass = true)
  @Import({SecurityConfig.class, OpenApiSecurityConfig.class, MyAccessDeniedHandlerimplements.class,
      XiaoZhiEndpoints.class, JwtTokenUtil.class, OpenApiExceptionHandler.class,
      ApiApplicationController.class, OpenApiController.class, ApiApplicationServiceImpl.class,
      UserProductBindServiceImpl.class,
      OpenAccessServiceImpl.class, OpenDeviceServiceImpl.class,
      OpenCatalogServiceImpl.class, OpenFirmwareServiceImpl.class, DeviceTokenService.class,
      OtaXiaozhiServiceImpl.class,
      ProductRoleServiceImpl.class, ProductVoiceDiyServiceImpl.class,
      OtaXiaozhiPassiveServiceImpl.class, OtaServiceImpl.class})
  @EnableJpaRepositories(basePackageClasses = ApiKeyRepository.class,
      includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
          classes = {ApiAccessLogRepository.class, ApiKeyRepository.class,
              ApiApplicationRepository.class, ApiApplicationProductBindRepository.class,
              ApiApplicationProviderRepository.class, LlmProviderInformationRepository.class,
              UserRepository.class, UserProductBindRepository.class,
              ApiActivationRepository.class, ProductRepository.class, ProductRoleRepository.class,
              OtaRepository.class, OtaXiaozhiRepository.class, OtaXiaozhiPassiveRepository.class,
              ProductVoiceDiyRepository.class}))
  static class Config {
    @Bean
    DataSource dataSource() {
      return new DriverManagerDataSource(
          "jdbc:h2:mem:icOpen;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1");
    }

    @Bean
    LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
      var factory = new LocalContainerEntityManagerFactoryBean();
      factory.setDataSource(source);
      factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
      factory.setManagedTypes(PersistenceManagedTypes.of(ApiAccessLogEntity.class.getName(),
          ApiKeyEntity.class.getName(), ApiApplicationEntity.class.getName(),
          ApiApplicationProductBindEntity.class.getName(),
          ApiApplicationProviderEntity.class.getName(),
          LlmProviderInformationEntity.class.getName(), ApiActivationEntity.class.getName(),
          UserEntity.class.getName(), UserProductBindEntity.class.getName(),
          ProductEntity.class.getName(), ProductRoleEntity.class.getName(),
          OtaEntity.class.getName(), OtaXiaozhiEntity.class.getName(),
          OtaXiaozhiPassiveEntity.class.getName(), ProductVoiceDiyEntity.class.getName()));
      factory.setJpaPropertyMap(Map.of("hibernate.dialect", "org.hibernate.dialect.MySQLDialect",
          "hibernate.hbm2ddl.auto", "create-drop", "hibernate.physical_naming_strategy",
          "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
      return factory;
    }

    @Bean
    JpaTransactionManager transactionManager(EntityManagerFactory f) {
      return new JpaTransactionManager(f);
    }

    @Bean
    UserDetailsService userDetailsServiceImpl() {
      return mock(UserDetailsService.class);
    }

    @Bean(destroyMethod = "destroy")
    LettuceConnectionFactory connection() {
      return new LettuceConnectionFactory("127.0.0.1", Integer.getInteger("open.redis.port", 6379));
    }

    @Bean
    StringRedisTemplate redis(LettuceConnectionFactory f) {
      var template = new StringRedisTemplate(f);
      String prefix = "integration:" + UUID.randomUUID() + ":";
      template
          .setKeySerializer(new org.springframework.data.redis.serializer.StringRedisSerializer() {
            @Override
            public byte[] serialize(String value) {
              return super.serialize(prefix + value);
            }
          });
      return template;
    }

    @Bean
    OpenQuotaService quota(StringRedisTemplate redis) {
      if (System.getProperty("open.redis.port") != null)
        return new OpenQuotaServiceImpl(redis);
      var quota = mock(OpenQuotaService.class);
      when(quota.take(any())).thenReturn(true);
      when(quota.takeActivation(any())).thenReturn(true);
      return quota;
    }
  }

  @Autowired
  WebApplicationContext context;
  @MockitoBean
  WxUserRepository wxUserRepository;
  @Autowired
  UserRepository userRepository;
  @Autowired
  ProductRepository products;
  @MockitoBean
  WxProductBindRepository wxProductBindRepository;
  @Autowired
  UserProductBindRepository userProductBindRepository;
  @MockitoBean
  ProductDeviceRepository productDeviceRepository;
  @MockitoBean
  ProductModelRepository productModelRepository;
  @MockitoBean
  OtaPassiveRepository otaPassiveRepository;
  @MockitoBean
  RedisUtil redisUtil;
  @MockitoBean
  UserConfigServiceImpl userConfigServiceImpl;
  @MockitoBean
  AdminConfigServiceImpl adminConfigServiceImpl;
  @MockitoBean
  YouthProtectionTool youthProtectionTool;
  @MockitoBean
  GlobalRoleReviewTool globalRoleReviewTool;
  @MockitoBean
  ProductLlmModelService productLlmModelService;
  @MockitoBean
  LlmProviderInformationService llmProviderInformationService;
  @Autowired
  LlmProviderInformationRepository llmProviders;
  @Autowired
  ApiKeyRepository keys;
  @Autowired
  OpenAccessService access;
  @Autowired
  OtaXiaozhiServiceImpl ota;
  @Autowired
  DeviceTokenService tokens;
  @Autowired
  OtaRepository firmware;
  @Autowired
  UserProductBindServiceImpl accountProducts;
  @Autowired
  OpenQuotaService quota;
  @Autowired
  OpenCatalogService catalogService;
  private MockMvc mvc;
  private final ObjectMapper json = new ObjectMapper();
  private String admin;
  private static final String APPS = "/api/v2/open/applications";
  private static final String OPEN = "/open/v1";
  private static final String ROLE = """
      {"assistantName":"robot","userName":"test","role":"teacher","roleIntroduction":"teach",
      "voice":"cosy_v3_flash_longanyang"}
      """;

  @BeforeEach
  void init() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    if (userRepository.findAllByUsername("admin").isEmpty())
      account("admin", "admin");
    admin = "Bearer " + JwtTokenUtil.createToken("admin", "[ROLE_admin]");
  }

  private UserEntity account(String name, String role) {
    var user = new UserEntity();
    user.setUsername(name);
    user.setRole(role);
    return userRepository.save(user);
  }

  private String jwt(UserEntity user) {
    return "Bearer "
        + JwtTokenUtil.createToken(user.getUsername(), "[ROLE_" + user.getRole() + "]");
  }

  private ProductEntity product(UserEntity owner, String name) {
    var product = new ProductEntity();
    product.setProductName(name);
    product.setKeyvalue("private-" + name);
    product = products.save(product);
    bindProduct(owner, product);
    return product;
  }

  private LlmProviderInformationEntity provider(UserEntity owner, String name) {
    var p = new LlmProviderInformationEntity();
    p.setProviderName(name);
    p.setBaseUrl("https://api.example.invalid/v1");
    p.setAppKey("sk-secret-" + name);
    p.setType("openai");
    p.setUserName(owner.getUsername());
    return llmProviders.save(p);
  }

  private void bindProduct(UserEntity owner, ProductEntity product) {
    var binding = new UserProductBindEntity();
    binding.setProductId(product.getId());
    binding.setUserId(owner.getId());
    userProductBindRepository.save(binding);
  }

  private JsonNode call(MockHttpServletRequestBuilder req, String credential, Object body)
      throws Exception {
    if (credential != null)
      req.header("Authorization", credential);
    if (body != null)
      req.contentType("application/json")
          .content(body instanceof String s ? s : json.writeValueAsString(body));
    var response = mvc.perform(req).andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true)).andReturn().getResponse();
    return json.readTree(response.getContentAsByteArray()).get("data");
  }

  private int app(int limit) throws Exception {
    return call(post(APPS), admin,
        Map.of("name", "Test", "productLimit", 2, "deviceLimit", 2, "dailyLimit", limit)).get("id")
            .asInt();
  }

  private JsonNode issue(int id, int rpm, String... scopes) throws Exception {
    return call(post(APPS + "/" + id + "/keys"), admin,
        Map.of("name", "sdk", "scopes", scopes, "requestsPerMinute", rpm));
  }

  @Test
  void registeredUsersChooseOnlyTheirOwnProductsAndLoseAccessOnUnbind() throws Exception {
    var owner = account("alice", "guest");
    var outsider = account("bob", "guest");
    var alice = jwt(owner);
    var a = product(owner, "A");
    var b = product(owner, "B");
    var c = product(owner, "C");
    var hidden = product(outsider, "Hidden");
    var application = call(post(APPS), alice, Map.of("name", "Alice app"));
    assertEquals(owner.getId(), application.get("ownerUserId").asInt());
    int id = application.get("id").asInt();
    String base = APPS + "/" + id;
    String grant = base + "/products/";
    var details = call(get(base), alice, null);
    assertEquals(3, details.get("products").size());
    assertFalse(details.toString().contains("private-"));
    assertFalse(details.toString().contains("Hidden"));
    assertTrue(details.get("productIds").isEmpty());
    mvc.perform(put(grant + hidden.getId()).header("Authorization", alice))
        .andExpect(status().isNotFound());
    call(put(grant + a.getId()), alice, null);
    call(put(grant + b.getId()), alice, null);
    var issued = call(post(base + "/keys"), alice, Map.of("name", "reader",
        "requestsPerMinute", 60, "scopes", List.of("product:read")));
    String key = "Bearer " + issued.get("secret").asText();
    String path = OPEN + "/products/";
    assertEquals(2, call(get(OPEN + "/products"), key, null).get("totalElements").asInt());
    call(get(path + a.getId()), key, null);
    call(get(path + b.getId()), key, null);
    mvc.perform(get(path + c.getId()).header("Authorization", key))
        .andExpect(status().isNotFound());
    call(delete(grant + a.getId()), alice, null);
    mvc.perform(get(path + a.getId()).header("Authorization", key))
        .andExpect(status().isNotFound());
    var unbind = new top.rslly.iot.param.request.UserBindProduct();
    unbind.setProductName(b.getProductName());
    unbind.setProductKey(b.getKeyvalue());
    assertTrue(accountProducts.userProductUnbind(unbind, alice).getSuccess());
    bindProduct(owner, b);
    assertTrue(access.ids(id).isEmpty());
    mvc.perform(get(path + b.getId()).header("Authorization", key))
        .andExpect(status().isNotFound());
    call(put(grant + b.getId()), alice, null);
    userProductBindRepository.deleteAllByProductId(b.getId());
    assertTrue(access.ids(id).isEmpty());
    mvc.perform(get(path + b.getId()).header("Authorization", key))
        .andExpect(status().isNotFound());
  }

  @Test
  void managementAndLogsArePrivateAndSelfServiceCannotMintTicketsOrRaiseLimits() throws Exception {
    String owner = jwt(account("owner", "guest"));
    String other = jwt(account("other", "guest"));
    int id = call(post(APPS), owner, Map.of("name", "Personal")).get("id").asInt();
    String base = APPS + "/" + id;
    var body = Map.of("name", "test", "scopes", List.of("product:read"), "requestsPerMinute", 20);
    var key = call(post(base + "/keys"), owner, body);
    String change = "/keys/" + key.get("id").asInt();
    assertEquals(1, call(get(APPS), owner, null).get("totalElements").asInt());
    assertEquals(0, call(get(APPS), other, null).get("totalElements").asInt());
    for (String actor : List.of(other, admin)) {
      for (var req : List.of(get(base), get(base + "/logs"),
          put(base + "/enabled").param("enabled", "false"), put(base + "/products/1"),
          delete(base + "/products/1"), put(base + change).param("state", "REVOKE"),
          post(base + "/keys").contentType("application/json")
              .content(json.writeValueAsBytes(body))))
        mvc.perform(req.header("Authorization", actor)).andExpect(status().isNotFound());
    }
    int otherId = call(post(APPS), other, Map.of("name", "Second")).get("id").asInt();
    mvc.perform(put(APPS + "/" + otherId + change).param("state", "REVOKE")
        .header("Authorization", other)).andExpect(status().isNotFound());
    call(get(OPEN + "/me"), "Bearer " + key.get("secret").asText(), null);
    assertEquals(1, call(get(base + "/logs"), owner, null).get("totalElements").asInt());
    call(put(base + change).param("state", "REVOKE"), owner, null);
    mvc.perform(post(APPS).header("Authorization", owner).contentType("application/json")
        .content("{\"name\":\"Big\",\"dailyLimit\":10001}")).andExpect(status().isBadRequest());
    mvc.perform(post(base + "/keys").header("Authorization", owner).contentType("application/json")
        .content("{\"name\":\"Big\",\"scopes\":[\"product:read\"],\"requestsPerMinute\":61}"))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/api/v2/open/activation-tickets").header("Authorization", owner)
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("deviceId", "a",
            "expiresAt", Instant.now().plusSeconds(60).toString()))))
        .andExpect(jsonPath("$.code").value(403));
  }

  @Test
  void productCreationBindsOwnerAndRespectsAccountLimitAcrossApplications() throws Exception {
    var user = account("maker", "guest");
    String actor = jwt(user);
    int id = call(post(APPS), actor, Map.of("name", "Maker")).get("id").asInt();
    var issued = call(post(APPS + "/" + id + "/keys"), actor, Map.of("name", "writer",
        "requestsPerMinute", 60, "scopes", List.of("product:write", "product:read")));
    String key = "Bearer " + issued.get("secret").asText();
    var created = call(post(OPEN + "/products"), key, Map.of("name", "New"));
    assertEquals(1, userProductBindRepository.findAllByUserIdAndProductId(
        user.getId(), created.get("productId").asInt()).size());
    product(user, "Already owned");
    mvc.perform(post(OPEN + "/products").contentType("application/json")
        .content("{\"name\":\"Over limit\"}").header("Authorization", key))
        .andExpect(status().isConflict());
    assertTrue(products.findAllByProductName("Over limit").isEmpty());
    userRepository.delete(user);
    mvc.perform(get(OPEN + "/me").header("Authorization", key))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void oneTimeVisibilityAndSeparateAuthenticationChains() throws Exception {
    int app = app(1000);
    String base = APPS + "/" + app;
    String guest = jwt(account("test", "guest"));
    mvc.perform(get(base).header("Authorization", guest)).andExpect(status().isNotFound());
    var issued = issue(app, 100, "product:read");
    String key = issued.get("secret").asText();
    String bearer = "Bearer " + key;
    assertTrue(key.startsWith("ic_sk_"));
    assertFalse(keys.findById(issued.get("id").asInt()).orElseThrow().getDigest().contains(key));
    String details = call(get(base), admin, null).toString();
    assertFalse(details.contains(key));
    assertFalse(details.contains("digest"));
    mvc.perform(get(base).header("Authorization", bearer))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("2001")));
    for (String invalid : List.of(admin, "Bearer ic_sk_bad", bearer + "x"))
      mvc.perform(get(OPEN + "/me").header("Authorization", invalid))
          .andExpect(status().isUnauthorized());
    mvc.perform(get(OPEN + "/me")).andExpect(status().isUnauthorized());
    call(get(OPEN + "/products"), bearer, null);
    mvc.perform(post(OPEN + "/products").contentType("application/json")
        .content("{\"name\":\"denied\"}").header("Authorization", bearer))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.errorCode").value(ResultCode.NO_PERMISSION.getCode()))
        .andExpect(jsonPath("$.errorMsg").isNotEmpty());
    var latestLog = call(get(base + "/logs"), admin, null).get("content").get(0);
    assertEquals(403, latestLog.get("status").asInt());
    String path = base + "/keys/" + issued.get("id").asInt();
    call(put(path).param("state", "DISABLE"), admin, null);
    assertTrue(access.authenticate(bearer).isEmpty());
    call(put(path).param("state", "ENABLE"), admin, null);
    call(put(base + "/enabled").param("enabled", "false"), admin, null);
    assertTrue(access.authenticate(bearer).isEmpty());
    call(put(base + "/enabled").param("enabled", "true"), admin, null);
    call(get(OPEN + "/me"), bearer, null);
    call(put(path).param("state", "REVOKE"), admin, null);
    mvc.perform(put(path).param("state", "ENABLE").header("Authorization", admin))
        .andExpect(status().isConflict());
    assertTrue(access.authenticate(bearer).isEmpty());
    assertFalse(call(get(base + "/logs"), admin, null).toString().contains(key));
  }

  @Test
  void productsAndAgentsAreScopedAndCreationRollsBackOnRejectedVoice() throws Exception {
    int a = app(1000), b = app(1000);
    String first = "Bearer "
        + issue(a, 200, "product:write", "agent:read", "agent:write").get("secret").asText();
    String second = "Bearer "
        + issue(b, 200, "product:read", "agent:read", "agent:write").get("secret").asText();
    mvc.perform(post(OPEN + "/agents").contentType("application/json")
        .content(ROLE.replace("cosy_v3_flash_longanyang", "invalid"))
        .header("Authorization", first)).andExpect(status().isBadRequest());
    assertTrue(access.ids(a).isEmpty());
    var agent = call(post(OPEN + "/agents"), first, ROLE);
    String detail = OPEN + "/agents/" + agent.get("agentId");
    String grant = APPS + "/" + b + "/products/" + agent.get("productId");
    call(get(detail), first, null);
    mvc.perform(get(detail).header("Authorization", second)).andExpect(status().isNotFound());
    mvc.perform(
        put(detail).header("Authorization", second).contentType("application/json").content(ROLE))
        .andExpect(status().isNotFound());
    assertEquals(0, call(get(OPEN + "/products"), second, null).get("totalElements").asInt());
    call(put(grant), admin, null);
    call(get(detail), second, null);
    call(delete(grant), admin, null);
    mvc.perform(get(detail).header("Authorization", second)).andExpect(status().isNotFound());
  }

  @Test
  void configurationUsesProductFromAgentAndMultiTenantAuthorizedProviderOnly() throws Exception {
    var owner = account("model-owner", "guest");
    var outsider = account("model-outsider", "guest");
    String ownerJwt = jwt(owner);
    var ownProvider = provider(owner, "DeepSeek");
    var otherProvider = provider(outsider, "OtherOpenAI");
    int app = call(post(APPS), ownerJwt, Map.of("name", "ModelApp")).get("id").asInt();
    String appBase = APPS + "/" + app;
    var details = call(get(appBase), ownerJwt, null);
    assertEquals(1, details.get("providers").size());
    assertFalse(details.toString().contains("sk-secret-"));
    assertFalse(details.toString().contains("OtherOpenAI"));

    // Owner cannot grant another user's provider.
    mvc.perform(put(appBase + "/providers/" + otherProvider.getId())
        .header("Authorization", ownerJwt))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.errorCode").value(ResultCode.RESOURCE_NOT_FOUND.getCode()));

    String key = "Bearer "
        + call(post(appBase + "/keys"), ownerJwt, Map.of("name", "model-key",
            "requestsPerMinute", 60, "scopes", List.of("product:write", "agent:write",
                "voice:read", "voice:write", "model:read", "model:write")))
                    .get("secret").asText();
    var agent = call(post(OPEN + "/agents"), key, ROLE);
    String path = OPEN + "/agents/" + agent.get("agentId");
    assertTrue(call(get(OPEN + "/voices"), key, null).size() > 0);
    call(put(path + "/voice"), key, Map.of("voice", "cosy_v3_flash_longanyang"));
    var settings = call(put(path + "/voice-settings"), key,
        Map.of("pitch", 1.0, "speed", 1.5, "productId", 100000));
    assertEquals(agent.get("productId"), settings.get("productId"));

    // Before provider authorization, provider list is empty and model binding is forbidden.
    assertEquals(0, call(get(OPEN + "/providers"), key, null).size());
    assertEquals(0, call(get(OPEN + "/models"), key, null).size());
    mvc.perform(put(path + "/model").header("Authorization", key).contentType("application/json")
        .content(json.writeValueAsBytes(Map.of("providerId", ownProvider.getId(),
            "modelName", "deepseek-chat", "toolsId", "1"))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value(ResultCode.NO_PERMISSION.getCode()));

    // Grant owner's provider to the application.
    call(put(appBase + "/providers/" + ownProvider.getId()), ownerJwt, null);
    doReturn(ResultTool.success(List.of("deepseek-chat", "deepseek-reasoner")))
        .when(llmProviderInformationService).getLLmProviderModelList(ownProvider.getId());

    var providersResp = call(get(OPEN + "/providers"), key, null);
    assertEquals(1, providersResp.size());
    assertEquals(ownProvider.getId(), providersResp.get(0).get("providerId").asInt());
    assertFalse(providersResp.toString().contains("sk-secret-"));

    var providerModels = call(get(OPEN + "/providers/" + ownProvider.getId() + "/models"),
        key, null);
    assertEquals("deepseek-chat", providerModels.get("models").get(0).asText());

    var allModels = call(get(OPEN + "/models"), key, null);
    assertEquals(1, allModels.size());
    assertEquals(ownProvider.getId(), allModels.get(0).get("providerId").asInt());

    // Model not belonging to the authorized provider is rejected.
    mvc.perform(put(path + "/model").header("Authorization", key).contentType("application/json")
        .content(json.writeValueAsBytes(Map.of("providerId", ownProvider.getId(),
            "modelName", "unapproved-model", "toolsId", "1"))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value(ResultCode.PARAM_NOT_VALID.getCode()));
    verifyNoInteractions(productLlmModelService);

    // Valid authorized provider + model succeeds.
    doReturn(ResultTool.success()).when(productLlmModelService).postProductLlmModel(any());
    call(put(path + "/model"), key,
        Map.of("providerId", ownProvider.getId(), "modelName", "deepseek-chat", "toolsId", "1"));
    verify(productLlmModelService).postProductLlmModel(argThat(
        p -> p.getProviderId() == ownProvider.getId()
            && p.getProductId() == agent.get("productId").asInt()
            && "deepseek-chat".equals(p.getModelName())));

    // Revoking provider grant takes effect immediately with no stale cache.
    call(delete(appBase + "/providers/" + ownProvider.getId()), ownerJwt, null);
    assertEquals(0, call(get(OPEN + "/providers"), key, null).size());
    mvc.perform(put(path + "/model").header("Authorization", key).contentType("application/json")
        .content(json.writeValueAsBytes(Map.of("providerId", ownProvider.getId(),
            "modelName", "deepseek-chat", "toolsId", "1"))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value(ResultCode.NO_PERMISSION.getCode()));
  }

  @Test
  void hardwareTicketOneUseRestrictedCredential() throws Exception {
    var ticket = call(post("/api/v2/open/activation-tickets"), admin,
        Map.of("deviceId", "test-unit", "expiresAt", Instant.now().plusSeconds(1200).toString()));
    var input = Map.of("deviceId", "test-unit", "ticket", ticket.get("secret").asText(), "clientId",
        "client-1234567890");
    var activated = call(post(OPEN + "/activate"), null, input);
    String key = "Bearer " + activated.get("apiKey").asText();
    assertFalse(access.authenticate(key).orElseThrow().scopes().contains("ota:publish"));
    mvc.perform(post(OPEN + "/agents").header("Authorization", key).contentType("application/json")
        .content(ROLE)).andExpect(status().isForbidden());
    mvc.perform(post(OPEN + "/activate").contentType("application/json")
        .content(json.writeValueAsBytes(input))).andExpect(status().isUnauthorized());
    assertEquals(1, call(get(OPEN + "/devices"), key, null).get("totalElements").asInt());
  }

  @Test
  void rejectsUnknownPermissionsExpiredKeysAndExcessProducts() throws Exception {
    int id = app(1000);
    String path = APPS + "/" + id + "/keys";
    mvc.perform(post(path).header("Authorization", admin).contentType("application/json")
        .content("{\"name\":\"invalid\",\"scopes\":[\"admin\"],\"requestsPerMinute\":100}"))
        .andExpect(status().isBadRequest());
    var issued = issue(id, 100, "product:write");
    String key = "Bearer " + issued.get("secret").asText();
    for (int i = 1; i <= 2; i++)
      call(post(OPEN + "/products"), key, Map.of("name", "item-" + i));
    mvc.perform(
        post(OPEN + "/products").header("Authorization", key).contentType("application/json")
            .content("{\"name\":\"excess\"}"))
        .andExpect(status().isConflict());
    assertEquals(2, access.ids(id).size());
    var row = keys.findById(issued.get("id").asInt()).orElseThrow();
    row.setExpiresAt(Instant.now().minusSeconds(1));
    keys.save(row);
    assertTrue(access.authenticate(key).isEmpty());
  }

  @Test
  void selfServiceEnforcesApplicationAndActiveKeyLimits() throws Exception {
    String owner = jwt(account("quota-owner", "guest"));
    int firstApp = -1;
    for (int i =
        1; i <= top.rslly.iot.param.request.OpenApiRequest.Application.MAX_APPLICATIONS; i++) {
      int id = call(post(APPS), owner, Map.of("name", "App-" + i)).get("id").asInt();
      if (firstApp < 0)
        firstApp = id;
    }
    mvc.perform(post(APPS).header("Authorization", owner).contentType("application/json")
        .content("{\"name\":\"Overflow\"}"))
        .andExpect(status().isConflict());

    String keyPath = APPS + "/" + firstApp + "/keys";
    int firstKeyId = -1;
    for (int i = 1; i <= top.rslly.iot.param.request.OpenApiRequest.Key.MAX_ACTIVE_KEYS; i++) {
      int keyId = call(post(keyPath), owner,
          Map.of("name", "Key-" + i, "scopes", List.of("product:read"), "requestsPerMinute", 10))
              .get("id").asInt();
      if (firstKeyId < 0)
        firstKeyId = keyId;
    }
    mvc.perform(post(keyPath).header("Authorization", owner).contentType("application/json")
        .content("{\"name\":\"Overflow\",\"scopes\":[\"product:read\"],\"requestsPerMinute\":10}"))
        .andExpect(status().isConflict());

    // Revoking one key frees a slot for issuing a replacement key.
    call(put(keyPath + "/" + firstKeyId).param("state", "REVOKE"), owner, null);
    call(post(keyPath), owner,
        Map.of("name", "Replacement", "scopes", List.of("product:read"), "requestsPerMinute", 10));
  }

  @Test
  void deviceVisionRejectsInvalidTokenWith401AndNoStore() throws Exception {
    mvc.perform(post("/api/v2/vision/explain").header("Authorization", "Bearer ic_dt_invalid"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.errorCode").value(ResultCode.USER_NOT_LOGIN.getCode()))
        .andExpect(jsonPath("$.errorMsg").isNotEmpty());
  }

  @Test
  void activationRateLimitAndStorageFailureReturn429And503() throws Exception {
    if (System.getProperty("open.redis.port") != null)
      return;
    String body =
        "{\"deviceId\":\"dev-1\",\"clientId\":\"client-1234567890\",\"ticket\":\"ic_act_dummy\"}";
    when(quota.takeActivation(any())).thenReturn(false);
    try {
      mvc.perform(post(OPEN + "/activate").contentType("application/json").content(body))
          .andExpect(status().isTooManyRequests())
          .andExpect(jsonPath("$.success").value(false))
          .andExpect(jsonPath("$.errorCode").value(ResultCode.TOO_MANY_REQUESTS.getCode()))
          .andExpect(jsonPath("$.errorMsg").isNotEmpty());
      when(quota.takeActivation(any()))
          .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("redis down"));
      mvc.perform(post(OPEN + "/activate").contentType("application/json").content(body))
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.success").value(false))
          .andExpect(jsonPath("$.errorCode").value(ResultCode.SERVICE_UNAVAILABLE.getCode()))
          .andExpect(jsonPath("$.errorMsg").isNotEmpty());
    } finally {
      reset(quota);
      when(quota.take(any())).thenReturn(true);
      when(quota.takeActivation(any())).thenReturn(true);
    }
  }

  @Test
  @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "open.redis.port",
      matches = "[0-9]+")
  void redisMinuteAndSharedDailyQuota() throws Exception {
    int id = app(2);
    String first = "Bearer " + issue(id, 1, "product:read").get("secret").asText();
    String second = "Bearer " + issue(id, 10, "product:read").get("secret").asText();
    call(get(OPEN + "/me"), first, null);
    mvc.perform(get(OPEN + "/me").header("Authorization", first))
        .andExpect(status().isTooManyRequests());
    assertEquals(2, call(get(OPEN + "/usage"), second, null).get("used").asInt());
    mvc.perform(get(OPEN + "/me").header("Authorization", second))
        .andExpect(status().isTooManyRequests());
  }

  private JsonNode check(String client) throws Exception {
    var req = new MockHttpServletRequest();
    req.addHeader("Device-Id", "test-board");
    req.addHeader("Client-Id", client);
    req.addHeader("Activation-Version", "2");
    req.setContent("{\"application\":{\"version\":\"1\"},\"board\":{}}".getBytes());
    return json.readTree(ota.otaEnable(req));
  }

  @Test
  @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "open.redis.port",
      matches = "[0-9]+")
  void deviceAndFirmwareSurviveKeyRotationUntilUnbound() throws Exception {
    int app = app(1000);
    var issued = issue(app, 100, "agent:write", "product:write", "device:bind", "ota:upload",
        "ota:publish", "ota:delete");
    String key = "Bearer " + issued.get("secret").asText();
    var agent = call(post(OPEN + "/agents"), key, ROLE);
    int product = agent.get("productId").asInt();
    String code = check("client-abc").at("/activation/code").asText();
    var bound = call(post(OPEN + "/devices/bind"), key,
        Map.of("code", code, "agentId", agent.get("agentId"), "nickName", "test"));
    assertTrue(tokens.consume(code).isEmpty());
    var file = new MockMultipartFile("file", "board.bin", "application/octet-stream",
        new byte[] {1, 2, 3});
    var fw = call(multipart(OPEN + "/firmwares").file(file).param("productId", "" + product)
        .param("name", "firmware"), key, null);
    int id = fw.get("firmwareId").asInt();
    try {
      String other = "Bearer "
          + issue(app(1000), 100, "ota:publish", "ota:read", "device:read").get("secret").asText();
      mvc.perform(get(OPEN + "/firmwares/" + id).header("Authorization", other))
          .andExpect(status().isNotFound());
      mvc.perform(get(OPEN + "/devices/" + bound.get("id")).header("Authorization", other))
          .andExpect(status().isNotFound());
      mvc.perform(
          post(OPEN + "/ota/publish").header("Authorization", other).contentType("application/json")
              .content(json.writeValueAsBytes(
                  Map.of("firmwareId", id, "productId", product, "version", "bad"))))
          .andExpect(status().isNotFound());
      var release = call(post(OPEN + "/ota/publish"), key,
          Map.of("firmwareId", id, "productId", product, "version", "2.1"));
      assertFalse(check("wrong").has("websocket"));
      var config = check("client-abc");
      assertEquals("2.1", config.at("/firmware/version").asText());
      assertTrue(config.at("/firmware/url").asText().endsWith(".bin"));
      String token = "Bearer " + config.at("/websocket/token").asText();
      assertTrue(tokens.matches(token, "test-board", product));
      assertFalse(tokens.matches(token, "other", product));
      assertFalse(tokens.matches(token, "test-board", product + 1));
      mvc.perform(get(OPEN + "/me").header("Authorization", token))
          .andExpect(status().isUnauthorized());
      call(delete(OPEN + "/ota/releases/" + release.get("id")), key, null);
      call(delete(OPEN + "/firmwares/" + id), key, null);
      call(put(APPS + "/" + app + "/keys/" + issued.get("id")).param("state", "REVOKE"), admin,
          null);
      assertTrue(tokens.matches(token, "test-board", product));
      String replacement = "Bearer " + issue(app, 100, "device:unbind").get("secret").asText();
      call(post(OPEN + "/devices/unbind"), replacement, Map.of("id", bound.get("id")));
      assertFalse(tokens.matches(token, "test-board", product));
    } finally {
      for (var entity : firmware.findAllById(id)) {
        java.nio.file.Files.deleteIfExists(
            java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), entity.getPath()));
      }
    }
  }
}
