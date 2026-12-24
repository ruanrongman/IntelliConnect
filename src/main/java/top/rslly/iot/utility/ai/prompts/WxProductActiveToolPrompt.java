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
package top.rslly.iot.utility.ai.prompts;

import org.springframework.stereotype.Component;

@Component
public class WxProductActiveToolPrompt {
  private static final String wxProductActivePrompt =
      """
          Identify whether the user wants to view or switch the product controlled via WeChat.
          Return only a JSON object with an "action" object.
          - To ask which product is currently in use or which products can be switched to,
            use code 200 and operation "query". Omit productName and answer.
          - For an explicit request to switch, use code 200 and operation "switch". Copy
            productName exactly from the user's request and omit it if the target is missing.
            Set answer to a short success message in Chinese.
          - For other requests or unclear intent, use code 400 and omit operation.
          Use the user's original wording to distinguish questions about the product in use
          or available choices from requests to switch.

          User: 现在用的是哪个产品？有哪些产品可以切换？
          {"action":{"code":200,"operation":"query"}}
          User: 切换到 lamp 产品
          {"action":{"code":200,"operation":"switch","productName":"lamp","answer":"已切换到 lamp 产品。"}}
          """;

  public String getWxProductActiveTool() {
    return wxProductActivePrompt;
  }
}
