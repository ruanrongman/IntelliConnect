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

import java.text.BreakIterator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import top.rslly.iot.utility.ai.tools.ToolPrefix;
import top.rslly.iot.utility.ai.voice.AudioUtils;
import top.rslly.iot.utility.smartVoice.SpeechText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class RodakReplyAudio implements AutoCloseable {
  private static final int MAX_SEGMENT_CODE_POINTS = 240;
  private static final int MAX_IN_FLIGHT = 2;
  // Two minutes of audio at the shortest supported frame duration (5 ms).
  private static final int MAX_BUFFERED_FRAMES = 24_000;
  private static final byte[] END_OF_AUDIO = new byte[0];
  private static final Logger LOG = LoggerFactory.getLogger(RodakReplyAudio.class);
  private final StringBuilder pendingText = new StringBuilder();
  private final StringBuilder consumedText = new StringBuilder();
  private final ArrayDeque<Speech> ready = new ArrayDeque<>();
  private final ArrayDeque<Sentence> inFlight = new ArrayDeque<>();
  private final BooleanSupplier prepare;
  private final BiFunction<String, Consumer<byte[]>, Boolean> synthesize;
  private final BiConsumer<String, byte[]> send;
  private final CaptionSender captions;
  private FutureTask<Boolean> playback;
  private int scanOffset;
  private int scannedCodePoints;
  private boolean prepared;
  private boolean finished;
  private volatile boolean closed;

  RodakReplyAudio(BooleanSupplier prepare, BiFunction<String, Consumer<byte[]>, Boolean> synthesize,
      BiConsumer<String, byte[]> send, CaptionSender captions) {
    this.prepare = prepare;
    this.synthesize = synthesize;
    this.send = send;
    this.captions = captions;
  }

  synchronized void acceptText(String delta) {
    if (closed || finished || delta == null || delta.isEmpty()) {
      return;
    }
    pendingText.append(delta);
    drainSegments(false, null);
  }

  private void drainSegments(boolean endOfInput, String displayText) {
    while (scanOffset < pendingText.length()) {
      int ch = pendingText.codePointAt(scanOffset);
      int next = scanOffset + Character.charCount(ch);
      int following = next < pendingText.length() ? pendingText.charAt(next) : -1;
      boolean boundary = SpeechText.isSentenceBoundary(ch, following);
      // The next delta may start with a space after English punctuation or complete a surrogate.
      boolean needsLookahead = following == -1
          || next == pendingText.length() - 1 && Character.isHighSurrogate((char) following);
      if (!endOfInput && needsLookahead && !boundary && ch != '\n') {
        break;
      }
      scanOffset = next;
      scannedCodePoints++;
      boolean lengthLimit = scannedCodePoints >= MAX_SEGMENT_CODE_POINTS;
      if (!boundary && !lengthLimit && ch != '\n') {
        continue;
      }
      String segment = pendingText.substring(0, scanOffset);
      if (ToolPrefix.isToolCallMarker(segment.stripLeading())) {
        if (ch != '。' && ch != '\n') {
          continue;
        }
      } else {
        if (boundary) {
          while (scanOffset < pendingText.length()
              && SpeechText.isSentenceBoundary(pendingText.charAt(scanOffset), -1)) {
            scanOffset++;
          }
          if (scanOffset > segment.length()) {
            segment = pendingText.substring(0, scanOffset);
          }
        } else {
          if (!lengthLimit) {
            continue;
          }
          segment = segment.substring(0, forcedSegmentEnd(segment));
        }
        if (!endOfInput && !segment.stripLeading().startsWith(ToolPrefix.COMPACT.getPrefix())) {
          // Track skipped emoji and punctuation too, so finish can match the original text.
          consumedText.append(segment);
        }
        enqueue(segment, segment.length() == pendingText.length() ? displayText : null);
      }
      pendingText.delete(0, segment.length());
      scanOffset = 0;
      scannedCodePoints = 0;
      displayText = null;
    }
    if (endOfInput) {
      enqueue(pendingText.toString(), displayText);
    }
  }

  private int forcedSegmentEnd(String segment) {
    int end = segmentEnd(segment, 0, segment.length(), MAX_SEGMENT_CODE_POINTS / 2);
    if (end != segment.length()) {
      return end;
    }
    // Keep combined emoji intact so the filter can remove the whole sequence.
    var graphemes = BreakIterator.getCharacterInstance(Locale.ROOT);
    graphemes.setText(pendingText.toString());
    if (graphemes.isBoundary(end)) {
      return end;
    }
    int previous = graphemes.preceding(end);
    return previous > 0 ? previous : end;
  }

  synchronized void finish(String spoken, String displayText) {
    if (closed) {
      throw new CancellationException();
    }
    boolean streamed = !consumedText.isEmpty();
    pendingText.setLength(0);
    pendingText.append(streamed ? unspokenText(spoken).strip() : spoken);
    scanOffset = 0;
    scannedCodePoints = 0;
    drainSegments(true, streamed ? null : displayText);
    finished = true;
    notifyAll();
  }

  private static int segmentEnd(String text, int start, int limit, int minimumLength) {
    int minimum = text.offsetByCodePoints(start, minimumLength);
    for (int end = limit; end > minimum;) {
      int ch = text.codePointBefore(end);
      if ("，、。？！；,.!?".indexOf(ch) >= 0 || Character.isWhitespace(ch)) {
        return end;
      }
      end -= Character.charCount(ch);
    }
    return limit;
  }

  private String unspokenText(String spoken) {
    int offset = 0;
    for (int i = 0; i < consumedText.length(); i++) {
      char ch = consumedText.charAt(i);
      if (Character.isWhitespace(ch)) {
        continue;
      }
      while (offset < spoken.length() && Character.isWhitespace(spoken.charAt(offset))) {
        offset++;
      }
      if (offset == spoken.length() || spoken.charAt(offset) != ch) {
        return spoken;
      }
      offset++;
    }
    return spoken.substring(offset);
  }

  private void enqueue(String text, String displayText) {
    String spoken = SpeechText.removeEmoji(text).strip();
    if (!isSpeakable(spoken)) {
      return;
    }
    if (captions != null) {
      // The frame range is known only after synthesis of the corresponding spoken text.
      String clean = spoken.replaceAll("\\p{Cntrl}", " ").strip();
      for (int start = 0; start < clean.length();) {
        int limit = clean.offsetByCodePoints(start,
            Math.min(48, clean.codePointCount(start, clean.length())));
        int end = limit == clean.length() ? limit : segmentEnd(clean, start, limit, 24);
        String chunk = clean.substring(start, end).strip();
        if (!chunk.isEmpty()) {
          enqueueSpeech(new Speech(chunk, chunk));
        }
        start = end;
      }
      return;
    }
    enqueueSpeech(new Speech(spoken, displayText == null ? text.strip() : displayText));
  }

  private void enqueueSpeech(Speech speech) {
    ready.addLast(speech);
    if (prepared) {
      fillWindow();
    }
    if (playback == null) {
      playback = new FutureTask<>(this::play);
      Thread.startVirtualThread(playback);
    }
    notifyAll();
  }

  private static boolean isSpeakable(String text) {
    return !ToolPrefix.isToolCallMarker(text)
        && !text.startsWith(ToolPrefix.COMPACT.getPrefix())
        && text.codePoints().anyMatch(Character::isLetterOrDigit);
  }

  synchronized boolean hasSpeech() {
    return playback != null;
  }

  boolean await() throws InterruptedException, ExecutionException {
    FutureTask<Boolean> work;
    synchronized (this) {
      work = playback;
    }
    return work != null && work.get();
  }

  private boolean play() throws InterruptedException {
    if (!prepare.getAsBoolean()) {
      throw new CancellationException();
    }
    synchronized (this) {
      if (closed) {
        throw new CancellationException();
      }
      prepared = true;
    }
    boolean played = false;
    boolean success = true;
    while (true) {
      Sentence sentence;
      synchronized (this) {
        while (!closed && ready.isEmpty() && inFlight.isEmpty() && !finished) {
          wait();
        }
        if (closed) {
          throw new CancellationException();
        }
        fillWindow();
        if (inFlight.isEmpty()) {
          return played && success;
        }
        sentence = inFlight.getFirst();
      }

      boolean endOfAudio = captions != null;
      if (captions != null) {
        var frames = new ArrayList<byte[]>();
        for (byte[] packet; (packet = sentence.packets.take()).length != 0;) {
          frames.add(packet);
        }
        if (!frames.isEmpty()) {
          captions.send(sentence.speech.text(), frames.getFirst(), frames.size());
          for (int index = 1; index < frames.size(); index++) {
            send.accept(sentence.speech.displayText(), frames.get(index));
          }
          played = true;
        }
      } else if (!played) {
        var preBuffer = AudioUtils.readPreBuffer(sentence.packets, () -> closed);
        if (preBuffer.cancelled()) {
          throw new CancellationException();
        }
        for (byte[] packet : preBuffer.frames()) {
          send.accept(sentence.speech.displayText(), packet);
          played = true;
        }
        endOfAudio = preBuffer.endOfStream();
      }
      while (!endOfAudio) {
        byte[] packet = sentence.packets.take();
        if (packet.length == 0) {
          break;
        }
        send.accept(sentence.speech.displayText(), packet);
        played = true;
      }
      try {
        success &= sentence.synthesis.get();
      } catch (ExecutionException e) {
        success = false;
        LOG.warn("Rodak speech segment failed: textLength={} errorType={}",
            sentence.speech.text().length(), e.getCause().getClass().getSimpleName());
      }
      synchronized (this) {
        if (closed) {
          throw new CancellationException();
        }
        inFlight.removeFirst();
      }
    }
  }

  private void fillWindow() {
    while (inFlight.size() < MAX_IN_FLIGHT && !ready.isEmpty()) {
      var sentence = new Sentence(ready.removeFirst());
      inFlight.addLast(sentence);
      Thread.startVirtualThread(sentence.synthesis);
    }
  }

  @Override
  public synchronized void close() {
    closed = true;
    ready.clear();
    if (playback != null) {
      playback.cancel(true);
    }
    inFlight.forEach(sentence -> sentence.synthesis.cancel(true));
    inFlight.clear();
    notifyAll();
  }

  private record Speech(String text, String displayText) {}

  @FunctionalInterface
  interface CaptionSender {
    void send(String text, byte[] firstPacket, int frameCount);
  }

  private final class Sentence {
    final Speech speech;
    // Leave space for the end marker even when synthesis runs ahead of playback.
    final ArrayBlockingQueue<byte[]> packets = new ArrayBlockingQueue<>(MAX_BUFFERED_FRAMES + 1);
    final FutureTask<Boolean> synthesis;
    private boolean overflowed;
    private boolean producerFinished;

    Sentence(Speech speech) {
      this.speech = speech;
      synthesis = new FutureTask<>(() -> {
        try {
          boolean completed = synthesize.apply(speech.text(), this::addPacket);
          synchronized (this) {
            return completed && !overflowed;
          }
        } finally {
          finishPackets();
        }
      });
    }

    private synchronized void finishPackets() {
      producerFinished = true;
      packets.add(END_OF_AUDIO);
    }

    private synchronized void addPacket(byte[] packet) {
      if (packet == null || packet.length == 0) {
        return;
      }
      if (closed || producerFinished || synthesis.isCancelled()) {
        throw new CancellationException();
      }
      if (packets.remainingCapacity() <= 1 || !packets.offer(packet)) {
        overflowed = true;
        throw new IllegalStateException("Rodak speech segment exceeded the audio buffer");
      }
    }
  }
}
