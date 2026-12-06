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
package top.rslly.iot.utility.ai.tools;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import top.rslly.iot.services.rodak.RodakTodoScheduler;
import top.rslly.iot.utility.SpringBeanUtils;

@DisallowConcurrentExecution
public class RodakTodoJob implements Job {
  @Override
  public void execute(JobExecutionContext context) {
    var data = context.getJobDetail().getJobDataMap();
    SpringBeanUtils.getBean(RodakTodoScheduler.class)
        .fire(data.getInt("taskId"), data.getLong("wakeAt"));
  }
}
