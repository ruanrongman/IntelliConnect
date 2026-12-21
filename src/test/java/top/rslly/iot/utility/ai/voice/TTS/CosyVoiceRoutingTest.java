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
package top.rslly.iot.utility.ai.voice.TTS;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.alibaba.dashscope.audio.ttsv2.SpeechSynthesisAudioFormat;
import com.alibaba.dashscope.audio.ttsv2.SpeechSynthesisParam;
import com.alibaba.dashscope.audio.ttsv2.SpeechSynthesizer;
import com.alibaba.dashscope.audio.http_tts.HttpSpeechSynthesisParam;
import com.alibaba.dashscope.audio.http_tts.HttpSpeechSynthesisResult;
import com.alibaba.dashscope.audio.http_tts.HttpSpeechSynthesizer;
import java.nio.ByteBuffer;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.aop.framework.ProxyFactory;
import top.rslly.iot.models.ProductRoleEntity;
import top.rslly.iot.services.agent.ProductRoleServiceImpl;
import top.rslly.iot.services.agent.ProductVoiceDiyServiceImpl;
import top.rslly.iot.utility.ai.voice.VoiceTimbre;

class CosyVoiceRoutingTest {
  private Text2audio service;
  private Object originalParam;

  @Test
  void missingOpusSettingUsesVoiceDefault() {
    new ApplicationContextRunner().withUserConfiguration(TtsOpusConfig.class).run(context -> {
      var config = context.getBean(TtsOpusConfig.class);
      assertEquals(5, config.createEncoder(16000, 60, 5).getEncoder().getComplexity());
    });
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 5, 10})
  void configuredOpusComplexityReachesEncoder(int complexity) {
    new ApplicationContextRunner().withUserConfiguration(TtsOpusConfig.class)
        .withPropertyValues("ai.tts.opus-complexity=" + complexity).run(context -> {
          var config = context.getBean(TtsOpusConfig.class);
          var encoder = config.createEncoder(24000, 20, 5);
          assertEquals(complexity, encoder.getEncoder().getComplexity());
          assertEquals(24000, encoder.getBitrate());
          assertEquals(1, encoder.encodePcmToOpus(new byte[960], true).size());
        });
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 11})
  void invalidOpusComplexityIsRejected(int complexity) {
    assertThrows(IllegalArgumentException.class, () -> new TtsOpusConfig(complexity));
  }

  @BeforeEach
  void setUp() {
    originalParam = ReflectionTestUtils.getField(Text2audio.class, "param");
    service = new Text2audio();
    service.setDashscopeMaxConcurrent(1);
    service.setApiKey("test-key-not-used-for-network");
  }

  @AfterEach
  void restoreParameters() {
    ReflectionTestUtils.setField(Text2audio.class, "param", originalParam);
  }

  @Test
  void cancelledRequestStopsWaitingForDashScopePermit() throws Exception {
    service.setDashscopeAcquireTimeoutMs(30_000);
    Semaphore semaphore = (Semaphore) ReflectionTestUtils.getField(service, "ttsSemaphore");
    assertNotNull(semaphore);
    semaphore.acquire();
    AtomicBoolean active = new AtomicBoolean(true);
    try (var mocked = mockConstruction(SpeechSynthesizer.class)) {
      Thread canceller = Thread.ofVirtual().start(() -> {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!semaphore.hasQueuedThreads() && System.nanoTime() < deadline) {
          LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
        active.set(false);
      });
      try {
        assertFalse(service.streamTextAudio("cancelled", "测试", 1.0f, 1.0f,
            "longxiaochun", active::get, packet -> fail("Cancelled speech emitted audio")));
        assertEquals(1, mocked.constructed().size());
        verify(mocked.constructed().getFirst(), never()).call(anyString());
        assertEquals(0, semaphore.availablePermits());
      } finally {
        active.set(false);
        canceller.join(5000);
      }
    } finally {
      semaphore.release();
    }
  }

  @Test
  void cancelledSynthesisEndsUpstreamRequestAndReturnsPermit() {
    AtomicBoolean active = new AtomicBoolean(true);
    try (var mocked = mockConstruction(SpeechSynthesizer.class, (synthesizer, context) -> {
      when(synthesizer.call(anyString())).thenAnswer(call -> {
        active.set(false);
        return null;
      });
    })) {
      assertFalse(service.streamTextAudio("cancelled", "测试", 1.0f, 1.0f,
          "longxiaochun", active::get, packet -> fail("Cancelled speech emitted audio")));
      verify(mocked.constructed().getFirst()).streamingCancel();
      Semaphore semaphore = (Semaphore) ReflectionTestUtils.getField(service, "ttsSemaphore");
      assertNotNull(semaphore);
      assertEquals(1, semaphore.availablePermits());
    }
  }

  static Stream<Arguments> routes() {
    return Stream.of(
        Arguments.of("longxiaochun", "cosyvoice-v3-flash", "longxiaochun_v3"),
        Arguments.of("longxiaoxia", "cosyvoice-v3-flash", "longxiaoxia_v3"),
        Arguments.of("longxiaocheng", "cosyvoice-v3-flash", "longsanshu_v3"),
        Arguments.of("longxiaobai", "cosyvoice-v3-flash", "longxing_v3"),
        Arguments.of("longshu", "cosyvoice-v3-flash", "longshu_v3"),
        Arguments.of("longtong", "cosyvoice-v3-flash", "longhuhu_v3"),
        Arguments.of("cosy_v3_flash_longxiaochun_v3", "cosyvoice-v3-flash", "longxiaochun_v3"),
        Arguments.of("cosy_v3_flash_longanyang", "cosyvoice-v3-flash", "longanyang"),
        Arguments.of("cosy_v2_longxiaochun_v2", "cosyvoice-v2", "longxiaochun_v2"),
        Arguments.of("cosy_v2_longyingxiao", "cosyvoice-v2", "longyingxiao"),
        Arguments.of("longwan", "cosyvoice-v3-flash", "longwan_v3"),
        Arguments.of("longwan_v3", "cosyvoice-v3-flash", "longwan_v3"),
        Arguments.of("longanyang", "cosyvoice-v3-flash", "longanyang"),
        Arguments.of("longanhuan", "cosyvoice-v3-flash", "longanhuan"),
        Arguments.of("unknown-legacy-voice", "cosyvoice-v3-flash", "longxiaochun_v3"),
        Arguments.of("  longxiaochun  ", "cosyvoice-v3-flash", "longxiaochun_v3"),
        Arguments.of("  cosy_v2_longxiaochun_v2  ", "cosyvoice-v2", "longxiaochun_v2"),
        Arguments.of(null, "cosyvoice-v3-flash", "longxiaochun_v3"));
  }

  @ParameterizedTest
  @MethodSource("routes")
  void synchronousAndStreamingRequestsUseSameRoute(String input, String model, String voice) {
    List<SpeechSynthesisParam> requests = new ArrayList<>();
    byte[] mp3 = {1, 2, 3};
    try (var mocked = mockConstruction(SpeechSynthesizer.class, (synthesizer, context) -> {
      requests.add((SpeechSynthesisParam) context.arguments().get(0));
      Object callback = context.arguments().get(1);
      when(synthesizer.call(anyString())).thenAnswer(invocation -> {
        if (callback instanceof Text2audio.ReactCallback streaming) {
          streaming.acceptPcm(new byte[1920]);
          streaming.onComplete();
        }
        return ByteBuffer.wrap(mp3);
      });
    })) {
      assertArrayEquals(mp3, Text2audio.synthesizeAndSaveAudio("测试", input).array());
      List<byte[]> chunks = new ArrayList<>();
      assertTrue(service.streamTextAudio("routing-test", "测试", 0.8f, 1.2f, input, chunks::add));
      assertFalse(chunks.isEmpty());
      assertEquals(2, mocked.constructed().size());
    }
    for (SpeechSynthesisParam request : requests) {
      assertEquals(model, request.getModel());
      assertEquals(voice, request.getVoice());
    }
    assertEquals(SpeechSynthesisAudioFormat.MP3_16000HZ_MONO_128KBPS, requests.get(0).getFormat());
    assertEquals(SpeechSynthesisAudioFormat.PCM_16000HZ_MONO_16BIT, requests.get(1).getFormat());
    assertEquals(0.8f, requests.get(1).getPitchRate());
    assertEquals(1.2f, requests.get(1).getSpeechRate());
  }

  @Test
  void rodakFactoryStreamsAt16KhzThroughTheSpringInterfaceProxy() {
    var proxyFactory = new ProxyFactory();
    proxyFactory.setTarget(service);
    proxyFactory.setInterfaces(TtsService.class);
    var proxy = (TtsService) proxyFactory.getProxy();
    assertTrue(Proxy.isProxyClass(proxy.getClass()));

    var factory = new TtsServiceFactory();
    ReflectionTestUtils.setField(factory, "text2audio", proxy);
    ReflectionTestUtils.setField(factory, "productRoleService", mock(ProductRoleServiceImpl.class));
    ReflectionTestUtils.setField(factory, "productVoiceDiyService",
        mock(ProductVoiceDiyServiceImpl.class));
    List<byte[]> frames = new ArrayList<>();
    try (var mocked = mockConstruction(SpeechSynthesizer.class, (synthesizer, context) -> {
      var request = (SpeechSynthesisParam) context.arguments().get(0);
      assertEquals(SpeechSynthesisAudioFormat.PCM_16000HZ_MONO_16BIT, request.getFormat());
      var callback = (Text2audio.ReactCallback) context.arguments().get(1);
      when(synthesizer.call(anyString())).thenAnswer(invocation -> {
        callback.acceptPcm(new byte[16000 * 60 / 1000 * 2]);
        assertEquals(1, frames.size());
        callback.onComplete();
        return null;
      });
    })) {
      assertTrue(factory.streamTextAudio("rodak-test", "测试", 7, 16000, 60, frames::add));
      assertEquals(1, mocked.constructed().size());
    }
    assertEquals(1, frames.size());
    assertTrue(frames.getFirst().length > 0);
  }

  @Test
  void allDefaultEntrypointsUseV3Flash() {
    List<SpeechSynthesisParam> requests = new ArrayList<>();
    try (var mocked = mockConstruction(SpeechSynthesizer.class, (synthesizer, context) -> {
      requests.add((SpeechSynthesisParam) context.arguments().get(0));
      when(synthesizer.call(anyString())).thenReturn(ByteBuffer.wrap(new byte[] {1}));
    })) {
      Text2audio.synthesizeAndSaveAudio("测试");
      service.asyncSynthesizeAndSaveAudio("测试", "routing-test");
      assertEquals(2, mocked.constructed().size());
    }
    requests.add((SpeechSynthesisParam) ReflectionTestUtils.getField(Text2audio.class, "param"));
    requests.forEach(request -> {
      assertEquals("cosyvoice-v3-flash", request.getModel());
      assertEquals("longxiaochun_v3", request.getVoice());
    });
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "\t"})
  void blankVoiceDefaultsToV3Flash(String voice) {
    assertEquals(new Text2audio.ResolvedVoice("cosyvoice-v3-flash", "longxiaochun_v3"),
        Text2audio.resolveVoice(voice));
  }

  @ParameterizedTest
  @CsvSource({
      "qwen-audio-3.1-tts-flash-nagi_ja, ja, nagi_ja",
      "qwen-audio-3.1-tts-flash-sailom_th, th, sailom_th",
      "qwen-audio-3.1-tts-flash-hiraya_tl, fil, hiraya_tl",
      "qwen-audio-3.1-tts-flash-brisa_es_mx, es, brisa_es_mx",
      "qwen-audio-3.1-tts-flash-aurora_pt_br, pt, aurora_pt_br",
      "qwen-audio-3.1-tts-flash-kiran_ne, other, kiran_ne",
      "qwen-audio-3.1-tts-flash-linde_nl, other, linde_nl",
      "qwen-audio-3.1-tts-flash-birk_da, other, birk_da",
      "qwen-audio-3.1-tts-flash-dao_lo, other, dao_lo",
      "qwen-audio-3.1-tts-flash-layaung_my, other, layaung_my"
  })
  void qwenVoiceCatalogRoutesToQwenModelAndLanguage(String voice, String hint, String suffix) {
    assertTrue(VoiceTimbre.isValidVoice(voice));
    var route = Text2audio.resolveQwenVoiceRoute(voice);
    assertEquals(hint, route.languageHint());
    assertEquals("qwen-audio-3.1-tts-flash-" + suffix, route.voice());
    assertEquals("qwen-audio-3.1-tts-flash|" + voice,
        Text2audio.resolveVoiceFingerprint(voice));
  }

  @ParameterizedTest
  @CsvSource({
      "qwen-audio-3.1-tts-flash-sailom_th, qwen-audio-3.1-tts-flash-sailom_th, th, สวัสดี",
      "qwen-audio-3.1-tts-flash-yuxiaoyun_v3.1, yuxiaoyun_v3.1, , 你好"
  })
  void qwenStreamingRequestCarriesModelVoiceLanguageAndPcm(String configuredVoice,
      String apiVoice, String languageHint, String text) {
    List<byte[]> packets = new ArrayList<>();
    try (var mocked = mockConstruction(HttpSpeechSynthesizer.class, (synthesizer, context) -> {
      doAnswer(invocation -> {
        HttpSpeechSynthesisParam request = invocation.getArgument(0);
        assertEquals("qwen-audio-3.1-tts-flash", request.getModel());
        assertEquals(apiVoice, request.getVoice());
        assertEquals("pcm", request.getFormat());
        assertEquals(16000, request.getSampleRate());
        if (languageHint == null) {
          assertTrue(request.getParameters() == null
              || !request.getParameters().containsKey("language_hints"));
        } else {
          assertEquals(List.of(languageHint), request.getParameters().get("language_hints"));
        }
        @SuppressWarnings("unchecked")
        var callback =
            (com.alibaba.dashscope.common.ResultCallback<HttpSpeechSynthesisResult>) invocation
                .getArgument(1);
        HttpSpeechSynthesisResult audio = new HttpSpeechSynthesisResult();
        audio.setAudioData(new byte[16000 * 60 / 1000 * 2]);
        callback.onEvent(audio);
        callback.onComplete();
        return null;
      }).when(synthesizer).streamCall(any(HttpSpeechSynthesisParam.class), any());
    })) {
      assertTrue(service.streamTextAudio("qwen-test", text, 1.0f, 1.0f,
          configuredVoice, 16000, 60, packets::add));
      assertEquals(1, mocked.constructed().size());
    }
    assertEquals(1, packets.size());
    assertTrue(packets.getFirst().length > 0);
  }

  @Test
  void everyPublishedQwenVoiceHasAValidModelRoute() {
    var voices = VoiceTimbre.stream()
        .map(VoiceTimbre::getTimbre)
        .filter(voice -> voice.startsWith("qwen-audio-3.1-tts-flash-"))
        .toList();
    assertEquals(107, voices.size());
    voices.forEach(voice -> {
      var route = Text2audio.resolveQwenVoiceRoute(voice);
      if (voice.endsWith("_v3.1")) {
        assertEquals(voice.substring("qwen-audio-3.1-tts-flash-".length()), route.voice());
        assertNull(route.languageHint());
      } else {
        assertEquals(voice, route.voice());
        assertFalse(route.languageHint().isBlank());
      }
    });
  }

  @Test
  void entireNewCatalogResolvesToFlash() {
    var voices = VoiceTimbre.stream()
        .filter(v -> v.getTimbre().startsWith("cosy_v3_flash_")).toList();
    assertEquals(88, voices.size());
    voices.forEach(v -> {
      var route = Text2audio.resolveVoice(v.getTimbre());
      assertEquals("cosyvoice-v3-flash", route.model());
      assertEquals(v.getTimbre().substring("cosy_v3_flash_".length()), route.voice());
    });
  }

  @ParameterizedTest
  @CsvSource({"longxiaochun,longxiaochun_v3", "longxiaoxia,longxiaoxia_v3",
      "longxiaocheng,longsanshu_v3", "longxiaobai,longxing_v3", "longshu,longshu_v3",
      "longtong,longhuhu_v3"})
  void legacyAliasesShareNewCacheFingerprintAndInvalidateOldCache(String legacy, String target) {
    var roleService = mock(ProductRoleServiceImpl.class);
    var voiceService = mock(ProductVoiceDiyServiceImpl.class);
    var factory = new TtsServiceFactory();
    ReflectionTestUtils.setField(factory, "productRoleService", roleService);
    ReflectionTestUtils.setField(factory, "productVoiceDiyService", voiceService);
    when(voiceService.findAllByProductId(7)).thenReturn(List.of());
    var role = new ProductRoleEntity();
    role.setVoice(legacy);
    when(roleService.findAllByProductId(7)).thenReturn(List.of(role));
    String upgraded = factory.getCacheFingerprint(7);
    assertEquals("dashscope|cosyvoice-v3-flash|" + target + "|1.0|1.0", upgraded);
    assertNotEquals("dashscope|" + legacy + "|1.0|1.0", upgraded);
    role.setVoice("cosy_v3_flash_" + target);
    assertEquals(upgraded, factory.getCacheFingerprint(7));
    role.setVoice(null);
    assertEquals("dashscope|cosyvoice-v3-flash|longxiaochun_v3|1.0|1.0",
        factory.getCacheFingerprint(7));
    role.setVoice("cosy_v2_longxiaochun_v2");
    assertEquals("dashscope|cosyvoice-v2|longxiaochun_v2|1.0|1.0", factory.getCacheFingerprint(7));
    role.setVoice("edge-zh-CN-XiaoxiaoNeural");
    assertEquals("edge|zh-CN-XiaoxiaoNeural|1.0|1.0", factory.getCacheFingerprint(7));
    role.setVoice("minimax-Chinese (Mandarin)_Warm_Bestie");
    assertEquals("minimax|Chinese (Mandarin)_Warm_Bestie|1.0|1.0", factory.getCacheFingerprint(7));
  }
}
