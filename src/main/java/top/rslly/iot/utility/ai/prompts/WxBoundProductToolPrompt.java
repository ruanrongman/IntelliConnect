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
public class WxBoundProductToolPrompt {
  private static final String wxProductBoundPrompt =
      """
          Identify what the user wants to do with their WeChat product bindings.
          Return only a JSON object with an "action" object.
          - To ask which products are already bound, use code 200 and operation "query".
            Omit productName, productKey and answer.
          - For an explicit request to bind or unbind, use code 200 and operation "bind" or
            "unbind". Copy productName and productKey exactly from the user's request. If a
            field is missing, omit it. Set answer to a short success message in Chinese and
            omit the key from the message.
          - For other requests or unclear intent, use code 400 and omit operation.
          Use the user's original wording to distinguish questions about existing bindings from
          requests to change a binding.

          User: 我绑定了哪些产品？
          {"action":{"code":200,"operation":"query"}}
          User: 绑定 air 产品，密钥是 12345
          {"action":{"code":200,"operation":"bind","productName":"air","productKey":"12345","answer":"已绑定 air 产品。"}}
          User: 解除绑定 air 产品，密钥是 12345
          {"action":{"code":200,"operation":"unbind","productName":"air","productKey":"12345","answer":"已解除 air 产品的绑定。"}}
          """;

  public String getWxProductBoundTool() {
    return wxProductBoundPrompt;
  }
}
