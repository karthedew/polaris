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

import static org.mockito.ArgumentMatchers.any;

import org.apache.polaris.core.auth.AuthorizationDecision;
import org.apache.polaris.core.auth.AuthorizationRequest;
import org.apache.polaris.core.auth.AuthorizationState;
import org.apache.polaris.core.auth.PolarisAuthorizer;
import org.apache.polaris.core.auth.PolarisPrincipal;
import org.apache.polaris.service.TestServices;
import org.apache.polaris.service.catalog.DefaultCatalogPrefixParser;
import org.apache.polaris.service.catalog.icechunk.api.PolarisCatalogIcechunkRepositoryApi;
import org.apache.polaris.service.config.ReservedProperties;
import org.mockito.Mockito;

/** Builds the Icechunk repository API on top of {@link TestServices}. */
final class IcechunkRepositoryTestApi {
  private IcechunkRepositoryTestApi() {}

  /** Returns the API with an authorizer that resolves the request and allows everything. */
  static PolarisCatalogIcechunkRepositoryApi of(TestServices services) {
    IcechunkRepositoryCatalogHandlerFactory handlerFactory =
        new IcechunkRepositoryCatalogHandlerFactory() {
          @Override
          public IcechunkRepositoryCatalogHandler createHandler(
              String catalogName, PolarisPrincipal principal) {
            return ImmutableIcechunkRepositoryCatalogHandler.builder()
                .catalogName(catalogName)
                .polarisPrincipal(principal)
                .callContext(services.newCallContext())
                .resolutionManifestFactory(services.resolutionManifestFactory())
                .metaStoreManager(services.metaStoreManager())
                .authorizer(allowAllAuthorizer())
                .storageAccessConfigProvider(services.storageAccessConfigProvider())
                .build();
          }
        };
    return new PolarisCatalogIcechunkRepositoryApi(
        new IcechunkRepositoryCatalogAdapter(
            services.newCallContext(),
            new DefaultCatalogPrefixParser(),
            ReservedProperties.NONE,
            handlerFactory));
  }

  /** An authorizer that resolves the request and allows everything. */
  static PolarisAuthorizer allowAllAuthorizer() {
    PolarisAuthorizer authorizer = Mockito.mock(PolarisAuthorizer.class);
    Mockito.doAnswer(
            invocation -> {
              AuthorizationState authzState = invocation.getArgument(0);
              authzState.resolve();
              return null;
            })
        .when(authorizer)
        .resolveAuthorizationInputs(any(), any(AuthorizationRequest.class));
    Mockito.when(authorizer.authorize(any(), any(AuthorizationRequest.class)))
        .thenReturn(AuthorizationDecision.allow());
    return authorizer;
  }
}
