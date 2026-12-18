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
package top.rslly.iot.services.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import top.rslly.iot.dao.AgentLongMemoryRepository;
import top.rslly.iot.dao.ProductAsrRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.ProductRoleRepository;
import top.rslly.iot.dao.ProductRouterSetRepository;
import top.rslly.iot.dao.ProductSkillsRepository;
import top.rslly.iot.dao.UserProductBindRepository;
import top.rslly.iot.dao.UserRepository;
import top.rslly.iot.dao.WxProductBindRepository;
import top.rslly.iot.dao.WxUserRepository;
import top.rslly.iot.models.ProductAsrEntity;
import top.rslly.iot.models.AgentLongMemoryEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.ProductRoleEntity;
import top.rslly.iot.models.ProductRouterSetEntity;
import top.rslly.iot.models.ProductSkillsEntity;
import top.rslly.iot.models.UserEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.param.response.ProductAsrResponse;
import top.rslly.iot.param.response.AgentLongMemoryResponse;
import top.rslly.iot.param.response.ProductRoleResponse;
import top.rslly.iot.param.response.ProductRouterSetResponse;
import top.rslly.iot.param.response.ProductSkillsResponse;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.result.ResultCode;

@ExtendWith(MockitoExtension.class)
class ProductConfigurationListTest {
  @Mock
  private AgentLongMemoryRepository agentLongMemoryRepository;
  @Mock
  private ProductRepository productRepository;
  @Mock
  private ProductAsrRepository productAsrRepository;
  @Mock
  private ProductSkillsRepository productSkillsRepository;
  @Mock
  private ProductRouterSetRepository productRouterSetRepository;
  @Mock
  private ProductRoleRepository productRoleRepository;
  @Mock
  private UserRepository userRepository;
  @Mock
  private UserProductBindRepository userProductBindRepository;
  @Mock
  private WxUserRepository wxUserRepository;
  @Mock
  private WxProductBindRepository wxProductBindRepository;

  @InjectMocks
  private ProductAsrServiceImpl asrService;
  @InjectMocks
  private ProductSkillsServiceImpl skillsService;
  @InjectMocks
  private ProductRouterSetServiceImpl routerSetService;
  @InjectMocks
  private ProductRoleServiceImpl roleService;
  @InjectMocks
  private AgentLongMemoryServiceImpl longMemoryService;
  @InjectMocks
  private ProductServiceImpl productService;

  @Test
  void asrSecondPagePreservesTotalAndAddsProductName() {
    var pageable = PageRequest.of(1, 1, Sort.by("id"));
    var config = new ProductAsrEntity();
    config.setId(8);
    config.setProductId(12);
    config.setAsrName("dashscope");
    config.setProviderName("default");
    when(productAsrRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(config), pageable, 3));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = asrService.getProductAsrPage("token", 2, 1, null);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(3, page.getTotalElements());
      assertEquals(List.of(new ProductAsrResponse(8, "default", "dashscope", "Product 12", 12)),
          page.getContent());
    }
  }

  @Test
  void skillsFilterUsesSelectedWeChatBoundProduct() {
    var user = new WxUserEntity();
    user.setAppid("app");
    user.setOpenid("openid");
    var binding = new WxProductBindEntity();
    binding.setProductId(12);
    var otherBinding = new WxProductBindEntity();
    otherBinding.setProductId(11);
    var skill = new ProductSkillsEntity();
    skill.setId(8);
    skill.setProductId(12);
    skill.setName("check-weather");
    skill.setDescription("Weather lookup");
    skill.setFilePath("weather.zip");
    var pageable = PageRequest.of(0, 10, Sort.by("id"));
    when(wxUserRepository.findAllByName("alice")).thenReturn(List.of(user));
    when(wxProductBindRepository.findAllByAppidAndOpenid("app", "openid"))
        .thenReturn(List.of(otherBinding, binding));
    when(productSkillsRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(new PageImpl<>(List.of(skill), pageable, 1));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_wx_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");

      var result = skillsService.getProductSkillPage("token", 1, 10, 12);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(List.of(new ProductSkillsResponse(8, 12, "Product 12", "check-weather",
          "Weather lookup", "weather.zip")), page.getContent());
    }
  }

  @Test
  void routerFilterUsesSelectedProductAndReturnsItsName() {
    var pageable = PageRequest.of(0, 5, Sort.by("id"));
    var router = new ProductRouterSetEntity();
    router.setId(8);
    router.setProductId(12);
    router.setPrompt("Route weather requests");
    when(productRouterSetRepository.findAllByProductId(12, pageable))
        .thenReturn(new PageImpl<>(List.of(router), pageable, 1));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = routerSetService.getProductRouterSetPage("token", 1, 5, 12);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(List.of(new ProductRouterSetResponse(8, 12, "Product 12",
          "Route weather requests")), page.getContent());
    }
  }

  @Test
  void productFiltersOutsideUserBindingsYieldEmptyPages() {
    var user = new UserEntity();
    user.setId(7);
    var binding = new UserProductBindEntity();
    binding.setProductId(11);
    when(userRepository.findAllByUsername("alice")).thenReturn(List.of(user));
    when(userProductBindRepository.findAllByUserId(7)).thenReturn(List.of(binding));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_guest]");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");

      for (var result : List.of(asrService.getProductAsrPage("token", 1, 5, 12),
          skillsService.getProductSkillPage("token", 1, 5, 12),
          routerSetService.getProductRouterSetPage("token", 1, 5, 12),
          roleService.getProductRolePage("token", 1, 5, 12),
          longMemoryService.getLongMemoryPage("token", 1, 5, 12))) {
        assertTrue(result.getSuccess());
        assertTrue(((Page<?>) result.getData()).isEmpty());
      }
    }
    verifyNoInteractions(productAsrRepository, productSkillsRepository, productRouterSetRepository,
        productRoleRepository, agentLongMemoryRepository, productRepository);
  }

  @Test
  void roleListAddsProductNameAndRetainsEditableFields() {
    var role = new ProductRoleEntity();
    role.setId(8);
    role.setProductId(12);
    role.setAssistantName("Assistant");
    role.setUserName("Visitor");
    role.setRole("Guide");
    role.setRoleIntroduction("A helpful guide.");
    role.setVoice("test-voice");
    when(productRoleRepository.findAll(Pageable.unpaged()))
        .thenReturn(new PageImpl<>(List.of(role)));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = roleService.getProductRole("token");

      assertTrue(result.getSuccess());
      assertEquals(List.of(new ProductRoleResponse(8, 12, "Product 12", "Assistant", "Visitor",
          "Guide", "A helpful guide.", "test-voice")), result.getData());
    }
  }

  @Test
  void emptyUnpagedListsReturnSuccessfulEmptyArrays() {
    var unpaged = Pageable.unpaged();
    when(productAsrRepository.findAll(unpaged)).thenReturn(Page.empty());
    when(productSkillsRepository.findAll(unpaged)).thenReturn(Page.empty());
    when(productRouterSetRepository.findAll(unpaged)).thenReturn(Page.empty());
    when(productRoleRepository.findAll(unpaged)).thenReturn(Page.empty());
    when(productRepository.findAll()).thenReturn(List.of());

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      for (var result : List.of(asrService.getProductAsr("token"),
          skillsService.getProductSkill("token"),
          routerSetService.getProductRouterSet("token"), roleService.getProductRole("token"),
          productService.getProduct("token"))) {
        assertTrue(result.getSuccess());
        assertEquals(List.of(), result.getData());
      }
    }
  }

  @Test
  void asrProductWithoutSettingsReturnsAnEmptyPage() {
    var pageable = PageRequest.of(0, 10, Sort.by("id"));
    when(productAsrRepository.findAllByProductId(12, pageable))
        .thenReturn(Page.empty(pageable));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = asrService.getProductAsrPage("token", 1, 10, 12);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertTrue(page.getContent().isEmpty());
      assertEquals(0, page.getTotalElements());
    }
    verifyNoInteractions(productRepository);
  }

  @Test
  void roleSecondPagePreservesTotalAndEditableFields() {
    var pageable = PageRequest.of(1, 1, Sort.by("id"));
    var role = new ProductRoleEntity();
    role.setId(8);
    role.setProductId(12);
    role.setAssistantName("Assistant");
    role.setUserName("Visitor");
    role.setRole("Guide");
    role.setRoleIntroduction("A helpful guide.");
    role.setVoice("test-voice");
    when(productRoleRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(role), pageable, 3));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = roleService.getProductRolePage("token", 2, 1, null);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(1, page.getNumber());
      assertEquals(3, page.getTotalElements());
      assertEquals(List.of(new ProductRoleResponse(8, 12, "Product 12", "Assistant", "Visitor",
          "Guide", "A helpful guide.", "test-voice")), page.getContent());
    }
  }

  @Test
  void configurationPagesUseDistinctUserBoundProducts() {
    var user = new UserEntity();
    user.setId(7);
    var binding = new UserProductBindEntity();
    binding.setProductId(12);
    var pageable = PageRequest.of(0, 5, Sort.by("id"));
    when(userRepository.findAllByUsername("alice")).thenReturn(List.of(user));
    when(userProductBindRepository.findAllByUserId(7)).thenReturn(List.of(binding, binding));
    when(productRoleRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(agentLongMemoryRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(productAsrRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(productSkillsRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(productRouterSetRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_guest]");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");

      for (var result : List.of(roleService.getProductRolePage("token", 1, 5, null),
          longMemoryService.getLongMemoryPage("token", 1, 5, null),
          asrService.getProductAsrPage("token", 1, 5, null),
          skillsService.getProductSkillPage("token", 1, 5, null),
          routerSetService.getProductRouterSetPage("token", 1, 5, null))) {
        assertTrue(result.getSuccess());
        assertTrue(((Page<?>) result.getData()).isEmpty());
      }
    }
    verifyNoInteractions(productRepository);
  }

  @Test
  void longMemorySecondPagePreservesTotalAndAddsProductName() {
    var pageable = PageRequest.of(1, 1, Sort.by("id"));
    var memory = new AgentLongMemoryEntity();
    memory.setId(8);
    memory.setProductId(12);
    memory.setMemoryKey("city");
    memory.setDescription("User city");
    memory.setMemoryValue("Beijing");
    when(agentLongMemoryRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(memory), pageable, 3));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = longMemoryService.getLongMemoryPage("token", 2, 1, null);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(1, page.getNumber());
      assertEquals(3, page.getTotalElements());
      assertEquals(List.of(new AgentLongMemoryResponse(8, 12, "Product 12", "city", "User city",
          "Beijing")), page.getContent());
    }
  }

  @Test
  void configurationFiltersUseSelectedWeChatBoundProduct() {
    var user = new WxUserEntity();
    user.setAppid("app");
    user.setOpenid("openid");
    var binding = new WxProductBindEntity();
    binding.setProductId(12);
    var otherBinding = new WxProductBindEntity();
    otherBinding.setProductId(11);
    var pageable = PageRequest.of(0, 5, Sort.by("id"));
    when(wxUserRepository.findAllByName("alice")).thenReturn(List.of(user));
    when(wxProductBindRepository.findAllByAppidAndOpenid("app", "openid"))
        .thenReturn(List.of(otherBinding, binding));
    when(productRoleRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(agentLongMemoryRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(productAsrRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(productSkillsRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));
    when(productRouterSetRepository.findAllByProductIdIn(List.of(12), pageable))
        .thenReturn(Page.empty(pageable));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_wx_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");

      for (var result : List.of(roleService.getProductRolePage("token", 1, 5, 12),
          longMemoryService.getLongMemoryPage("token", 1, 5, 12),
          asrService.getProductAsrPage("token", 1, 5, 12),
          skillsService.getProductSkillPage("token", 1, 5, 12),
          routerSetService.getProductRouterSetPage("token", 1, 5, 12))) {
        assertTrue(result.getSuccess());
        assertTrue(((Page<?>) result.getData()).isEmpty());
      }
    }
    verifyNoInteractions(productRepository);
  }

  @Test
  void emptyConfigurationPagesPreserveExistingTotals() {
    var pageable = PageRequest.of(1, 5, Sort.by("id"));
    when(productRoleRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 3));
    when(agentLongMemoryRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 3));
    when(productAsrRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 3));
    when(productSkillsRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 3));
    when(productRouterSetRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 3));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      for (var result : List.of(roleService.getProductRolePage("token", 2, 5, null),
          longMemoryService.getLongMemoryPage("token", 2, 5, null),
          asrService.getProductAsrPage("token", 2, 5, null),
          skillsService.getProductSkillPage("token", 2, 5, null),
          routerSetService.getProductRouterSetPage("token", 2, 5, null))) {
        assertTrue(result.getSuccess());
        var page = (Page<?>) result.getData();
        assertTrue(page.isEmpty());
        assertEquals(3, page.getTotalElements());
        assertEquals(1, page.getNumber());
      }
    }
    verifyNoInteractions(productRepository);
  }

  @Test
  void longMemoryUnpagedListRetainsItsResponseAndEmptyFailure() {
    var memory = new AgentLongMemoryEntity();
    memory.setId(8);
    memory.setProductId(12);
    memory.setMemoryKey("city");
    memory.setMemoryValue("Beijing");
    when(agentLongMemoryRepository.findAll(Pageable.unpaged()))
        .thenReturn(new PageImpl<>(List.of(memory)), Page.empty());

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = longMemoryService.getLongMemory("token");

      assertTrue(result.getSuccess());
      assertEquals(List.of(memory), result.getData());
      assertEquals(ResultCode.COMMON_FAIL.getCode(),
          longMemoryService.getLongMemory("token").getErrorCode());
    }
    verifyNoInteractions(productRepository);
  }

  @Test
  void invalidConfigurationPagingParametersFailBeforeQuerying() {
    for (int[] params : List.of(new int[] {0, 5, 12}, new int[] {1, 0, 12},
        new int[] {1, 5, 0}, new int[] {Integer.MAX_VALUE, 5, 12})) {
      assertEquals(ResultCode.PARAM_NOT_VALID.getCode(),
          roleService.getProductRolePage("token", params[0], params[1], params[2]).getErrorCode());
      assertEquals(ResultCode.PARAM_NOT_VALID.getCode(),
          longMemoryService.getLongMemoryPage("token", params[0], params[1], params[2])
              .getErrorCode());
      assertEquals(ResultCode.PARAM_NOT_VALID.getCode(),
          asrService.getProductAsrPage("token", params[0], params[1], params[2]).getErrorCode());
      assertEquals(ResultCode.PARAM_NOT_VALID.getCode(),
          skillsService.getProductSkillPage("token", params[0], params[1], params[2])
              .getErrorCode());
      assertEquals(ResultCode.PARAM_NOT_VALID.getCode(),
          routerSetService.getProductRouterSetPage("token", params[0], params[1], params[2])
              .getErrorCode());
    }
    verifyNoInteractions(productRoleRepository, agentLongMemoryRepository, productRepository,
        productAsrRepository, productSkillsRepository, productRouterSetRepository,
        userRepository, wxUserRepository, userProductBindRepository, wxProductBindRepository);
  }

  @Test
  void selectedProductPagesReturnNamesForAdmin() {
    var pageable = PageRequest.of(0, 5, Sort.by("id"));
    var role = new ProductRoleEntity();
    role.setId(8);
    role.setProductId(12);
    var memory = new AgentLongMemoryEntity();
    memory.setId(9);
    memory.setProductId(12);
    var asr = new ProductAsrEntity();
    asr.setId(10);
    asr.setProductId(12);
    var skill = new ProductSkillsEntity();
    skill.setId(11);
    skill.setProductId(12);
    when(productRoleRepository.findAllByProductId(12, pageable))
        .thenReturn(new PageImpl<>(List.of(role), pageable, 1));
    when(agentLongMemoryRepository.findAllByProductId(12, pageable))
        .thenReturn(new PageImpl<>(List.of(memory), pageable, 1));
    when(productAsrRepository.findAllByProductId(12, pageable))
        .thenReturn(new PageImpl<>(List.of(asr), pageable, 1));
    when(productSkillsRepository.findAllByProductId(12, pageable))
        .thenReturn(new PageImpl<>(List.of(skill), pageable, 1));
    when(productRepository.findAllByIdIn(List.of(12))).thenReturn(List.of(product(12)));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var rolePage = (Page<?>) roleService.getProductRolePage("token", 1, 5, 12).getData();
      var memoryPage = (Page<?>) longMemoryService.getLongMemoryPage("token", 1, 5, 12).getData();
      var asrPage = (Page<?>) asrService.getProductAsrPage("token", 1, 5, 12).getData();
      var skillPage = (Page<?>) skillsService.getProductSkillPage("token", 1, 5, 12).getData();

      assertEquals("Product 12", ((ProductRoleResponse) rolePage.getContent().getFirst())
          .getProductName());
      assertEquals("Product 12", ((AgentLongMemoryResponse) memoryPage.getContent().getFirst())
          .getProductName());
      assertEquals("Product 12", ((ProductAsrResponse) asrPage.getContent().getFirst())
          .getProductName());
      assertEquals("Product 12", ((ProductSkillsResponse) skillPage.getContent().getFirst())
          .getProductName());
    }
  }

  @Test
  void configurationPagesReturnEmptyWhenUsersHaveNoBindings() {
    var wxUser = new WxUserEntity();
    wxUser.setAppid("app");
    wxUser.setOpenid("openid");
    var user = new UserEntity();
    user.setId(7);
    when(wxUserRepository.findAllByName("alice")).thenReturn(List.of(wxUser));
    when(userRepository.findAllByUsername("alice")).thenReturn(List.of(user));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");
      for (String role : List.of("ROLE_wx_user", "[ROLE_guest]")) {
        jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn(role);

        for (var result : List.of(roleService.getProductRolePage("token", 2, 5, null),
            longMemoryService.getLongMemoryPage("token", 2, 5, null),
            asrService.getProductAsrPage("token", 2, 5, null),
            skillsService.getProductSkillPage("token", 2, 5, null),
            routerSetService.getProductRouterSetPage("token", 2, 5, null))) {
          assertTrue(result.getSuccess());
          var page = (Page<?>) result.getData();
          assertTrue(page.isEmpty());
          assertEquals(0, page.getTotalElements());
          assertEquals(1, page.getNumber());
        }
      }
    }
    verifyNoInteractions(productRoleRepository, agentLongMemoryRepository, productAsrRepository,
        productSkillsRepository, productRouterSetRepository, productRepository);
  }

  private ProductEntity product(int id) {
    var product = new ProductEntity();
    product.setId(id);
    product.setProductName("Product " + id);
    return product;
  }
}
