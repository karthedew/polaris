/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.polaris.service.catalog.icechunk;

import org.apache.polaris.core.config.FeatureConfiguration;
import org.apache.polaris.core.config.PolarisConfiguration;

/** Feature flags of the Icechunk repository extension. */
public final class IcechunkRepositoryConfiguration {
  private IcechunkRepositoryConfiguration() {}

  public static final FeatureConfiguration<Boolean> ENABLE_ICECHUNK_REPOSITORIES =
      PolarisConfiguration.<Boolean>builder()
          .key("ENABLE_ICECHUNK_REPOSITORIES")
          .description("If true, the Icechunk repository endpoints are enabled.")
          .defaultValue(false)
          .buildFeatureConfiguration();
}
