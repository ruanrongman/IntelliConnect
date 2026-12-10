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
package top.rslly.iot.utility.smartVoice;

import java.util.regex.Pattern;

public final class SpeechText {
  private static final String PUNCTUATION = "？！：；~。～।॥؟؛។៕။";
  private static final String[] PUNCTUATION_PAIRS = {"? ", "! ", "\" ", " \"", ": ", ", ", ". "};
  private static final Pattern EMOJI = Pattern.compile(
      "[#*0-9]\\x{FE0F}?\\x{20E3}|(?=[\\x{1F300}-\\x{1F64F}\\x{1F680}-\\x{1F6FF}"
          + "\\x{1F1E0}-\\x{1F1FF}\\x{2600}-\\x{27BF}\\x{1F900}-\\x{1F9FF}"
          + "\\x{1FA70}-\\x{1FAFF}\\p{IsEmoji_Presentation}]|\\p{IsEmoji}\\x{FE0F})\\X|\\x{FE0F}");

  private SpeechText() {}

  public static String removeEmoji(String text) {
    return EMOJI.matcher(text).replaceAll("");
  }

  static int punctuationPosition(String text) {
    for (int index = 0; index < text.length(); index++) {
      if (PUNCTUATION.indexOf(text.charAt(index)) >= 0) {
        return index;
      }
    }
    for (String pair : PUNCTUATION_PAIRS) {
      int index = text.indexOf(pair);
      if (index >= 0) {
        return index;
      }
    }
    return -1;
  }

  public static boolean isSentenceBoundary(int current, int next) {
    if (PUNCTUATION.indexOf(current) >= 0) {
      return true;
    }
    for (String pair : PUNCTUATION_PAIRS) {
      if (current == pair.charAt(0) && next == pair.charAt(1)) {
        return true;
      }
    }
    return false;
  }
}
