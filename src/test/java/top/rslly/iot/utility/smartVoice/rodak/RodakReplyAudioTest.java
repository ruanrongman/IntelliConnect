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
package top.rslly.iot.utility.smartVoice.rodak;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RodakReplyAudioTest {
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void filtersEmojiAndSplitsStreamingAndCompleteText(boolean streaming) throws Exception {
    var spoken = new ArrayList<String>();
    var captions = new ArrayList<String>();
    var deltas = List.of("😊。版本 1.", "2👍🏻，说明:", " ready, 下一句👩‍💻～！", "尾巴🇨🇳");
    String reply = String.join("", deltas);

    try (var audio = new RodakReplyAudio(() -> true, (text, packets) -> {
      packets.accept(text.getBytes(StandardCharsets.UTF_8));
      return true;
    }, (text, packet) -> fail("Unexpected extra audio frame"), (text, packet, count) -> {
      captions.add(text);
      spoken.add(new String(packet, StandardCharsets.UTF_8));
    })) {
      if (streaming) {
        deltas.forEach(audio::acceptText);
      }
      audio.finish(reply, reply);
      assertTrue(audio.await());
    }

    assertEquals(List.of("版本 1.2，说明:", "ready,", "下一句～！", "尾巴"), spoken);
    assertEquals(spoken, captions);
  }

  @Test
  void splitsAsianLanguageRepliesAtNativeSentenceMarks() throws Exception {
    var deltas = List.of("नमस्ते।", "حال شما چطور است؟", "സുഖമാണോ?");
    var spoken = new ArrayList<String>();
    try (var audio = new RodakReplyAudio(() -> true, (text, packets) -> {
      packets.accept(text.getBytes(StandardCharsets.UTF_8));
      return true;
    }, (text, packet) -> spoken.add(new String(packet, StandardCharsets.UTF_8)), null)) {
      deltas.forEach(audio::acceptText);
      String reply = String.join("", deltas);
      audio.finish(reply, reply);
      assertTrue(audio.await());
    }
    assertEquals(deltas, spoken);
  }

  @Test
  void emojiOnlyDoesNotQueueSpeech() throws Exception {
    String reply = "👍🏻 1️⃣ 👩‍💻。";
    try (var audio = new RodakReplyAudio(() -> fail("Unexpected playback"),
        (text, packets) -> fail("Unexpected synthesis"),
        (text, packet) -> fail("Unexpected audio frame"), null)) {
      audio.acceptText(reply);
      audio.finish(reply, reply);
      assertFalse(audio.await());
      assertFalse(audio.hasSpeech());
    }
  }

  @Test
  void lengthLimitKeepsEmojiIntactAcrossDeltas() throws Exception {
    var spoken = new ArrayList<String>();
    String prefix = "字".repeat(239);
    try (var audio = new RodakReplyAudio(() -> true, (text, packets) -> {
      packets.accept(text.getBytes(StandardCharsets.UTF_8));
      return true;
    }, (text, packet) -> spoken.add(new String(packet, StandardCharsets.UTF_8)), null)) {
      audio.acceptText(prefix + "1");
      audio.acceptText("\uFE0F\u20E3后续。");
      String reply = prefix + "1️⃣后续。";
      audio.finish(reply, reply);
      assertTrue(audio.await());
    }
    assertEquals(List.of(prefix, "后续。"), spoken);
  }
}
