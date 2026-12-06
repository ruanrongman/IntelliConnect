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
package top.rslly.iot.utility.ai.voice;

import ai.onnxruntime.OrtException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;


public class SlieroVadDetector {
  // OnnxModel model used for speech processing
  private final SlieroVadOnnxModel model;
  // Threshold for speech start
  private final float startThreshold;
  // Threshold for speech end
  private final float endThreshold;
  // Sampling rate
  private final int samplingRate;
  // Minimum number of silence samples to determine the end threshold of speech
  private final float minSilenceSamples;
  // Additional number of samples for speech start or end to calculate speech start or end time
  private final float speechPadSamples;
  // Whether in the triggered state (i.e. whether speech is being detected)
  private boolean triggered;
  // Temporarily stored number of speech end samples
  private int tempEnd;
  // Number of samples currently being processed
  private int currentSample;
  private int consecutiveSpeechSamples;
  private boolean closed;


  public SlieroVadDetector(String modelPath,
      float startThreshold,
      float endThreshold,
      int samplingRate,
      int minSilenceDurationMs,
      int speechPadMs) throws OrtException {
    // Check if the sampling rate is 8000 or 16000, if not, throw an exception
    if (samplingRate != 8000 && samplingRate != 16000) {
      throw new IllegalArgumentException(
          "does not support sampling rates other than [8000, 16000]");
    }

    // Initialize the parameters
    this.model = new SlieroVadOnnxModel(modelPath);
    this.startThreshold = startThreshold;
    this.endThreshold = endThreshold;
    this.samplingRate = samplingRate;
    this.minSilenceSamples = samplingRate * minSilenceDurationMs / 1000f;
    this.speechPadSamples = samplingRate * speechPadMs / 1000f;
    // Reset the state
    reset();
  }

  // Method to reset the state, including the model state, trigger state, temporary end time, and
  // current sample count
  public void reset() {
    if (closed) {
      return;
    }
    model.resetStates();
    triggered = false;
    tempEnd = 0;
    currentSample = 0;
    consecutiveSpeechSamples = 0;
  }

  // apply method for processing the audio array, returning possible speech start or end times
  public Map<String, Double> apply(byte[] data, boolean returnSeconds) {
    return apply(data, returnSeconds, 0);
  }

  Map<String, Double> apply(byte[] data, boolean returnSeconds, int minSpeechDurationMs) {
    synchronized (this) {
      if (closed) {
        return Collections.emptyMap();
      }

      // Convert the byte array to a float array
      float[] audioData = new float[data.length / 2];
      for (int i = 0; i < audioData.length; i++) {
        audioData[i] = ((data[i * 2] & 0xff) | (data[i * 2 + 1] << 8)) / 32767.0f;
      }

      // Get the length of the audio array as the window size
      int windowSizeSamples = audioData.length;
      // Update the current sample count
      currentSample += windowSizeSamples;

      // Call the model to get the prediction probability of speech
      float speechProb = 0;
      try {
        speechProb = model.call(new float[][] {audioData}, samplingRate)[0];
      } catch (OrtException e) {
        throw new RuntimeException(e);
      }

      // If the speech probability is greater than the threshold and the temporary end time is not
      // 0,
      // reset the temporary end time
      // This indicates that the speech duration has exceeded expectations and needs to recalculate
      // the end time
      if (speechProb >= startThreshold && tempEnd != 0) {
        tempEnd = 0;
      }

      if (!triggered) {
        consecutiveSpeechSamples = speechProb >= startThreshold
            ? consecutiveSpeechSamples + windowSizeSamples
            : 0;
        if (consecutiveSpeechSamples == 0
            || consecutiveSpeechSamples < samplingRate * minSpeechDurationMs / 1000) {
          return Collections.emptyMap();
        }
        triggered = true;
        int speechStart =
            (int) (currentSample - consecutiveSpeechSamples + windowSizeSamples - speechPadSamples);
        consecutiveSpeechSamples = 0;
        speechStart = Math.max(speechStart, 0);
        Map<String, Double> result = new HashMap<>();
        if (returnSeconds) {
          double speechStartSeconds = speechStart / (double) samplingRate;
          double roundedSpeechStart =
              BigDecimal.valueOf(speechStartSeconds).setScale(1, RoundingMode.HALF_UP)
                  .doubleValue();
          result.put("start", roundedSpeechStart);
        } else {
          result.put("start", (double) speechStart);
        }

        return result;
      }

      // If the speech probability is less than a certain threshold and in the triggered state,
      // calculate the speech end time
      if (speechProb < endThreshold && triggered) {
        if (tempEnd == 0) {
          tempEnd = currentSample;
        }
        if (currentSample - tempEnd < minSilenceSamples) {
          return Collections.emptyMap();
        } else {
          int speechEnd = (int) (tempEnd + speechPadSamples);
          tempEnd = 0;
          triggered = false;
          Map<String, Double> result = new HashMap<>();

          if (returnSeconds) {
            double speechEndSeconds = speechEnd / (double) samplingRate;
            double roundedSpeechEnd =
                BigDecimal.valueOf(speechEndSeconds).setScale(1, RoundingMode.HALF_UP)
                    .doubleValue();
            result.put("end", roundedSpeechEnd);
          } else {
            result.put("end", (double) speechEnd);
          }
          return result;
        }
      }

      return Collections.emptyMap();
    }
  }

  synchronized void confirmSpeechStarted() {
    triggered = true;
    tempEnd = 0;
    consecutiveSpeechSamples = 0;
  }

  public void close() throws OrtException {
    synchronized (this) {
      if (closed) {
        return;
      }
      closed = true;
      reset();
      model.close();
    }
  }
}
