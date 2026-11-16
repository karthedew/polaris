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

import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.BadRequestException;
import org.apache.polaris.core.auth.PolarisPrincipal;
import org.apache.polaris.core.config.FeatureConfiguration;
import org.apache.polaris.core.config.RealmConfig;
import org.apache.polaris.core.context.CallContext;
import org.apache.polaris.core.context.RealmContext;
import org.apache.polaris.core.entity.PolarisEntityConstants;
import org.apache.polaris.core.rest.NamespaceUtils;
import org.apache.polaris.core.rest.PolarisResourcePaths;
import org.apache.polaris.service.catalog.AccessDelegationMode;
import org.apache.polaris.service.catalog.CatalogPrefixParser;
import org.apache.polaris.service.catalog.api.PolarisCatalogIcechunkRepositoryApiService;
import org.apache.polaris.service.catalog.common.CatalogAdapter;
import org.apache.polaris.service.catalog.validation.EntityNameValidator;
import org.apache.polaris.service.config.ReservedProperties;
import org.apache.polaris.service.types.CreateIcechunkRepositoryRequest;
import org.apache.polaris.service.types.ListIcechunkRepositoriesResponse;
import org.apache.polaris.service.types.LoadIcechunkRepositoryCredentialsResponse;
import org.apache.polaris.service.types.LoadIcechunkRepositoryResponse;

@RequestScoped
public class IcechunkRepositoryCatalogAdapter
    implements PolarisCatalogIcechunkRepositoryApiService, CatalogAdapter {

  private final RealmConfig realmConfig;
  private final ReservedProperties reservedProperties;
  private final CatalogPrefixParser prefixParser;
  private final IcechunkRepositoryCatalogHandlerFactory handlerFactory;

  @Inject
  public IcechunkRepositoryCatalogAdapter(
      CallContext callContext,
      CatalogPrefixParser prefixParser,
      ReservedProperties reservedProperties,
      IcechunkRepositoryCatalogHandlerFactory handlerFactory) {
    this.realmConfig = callContext.getRealmConfig();
    this.prefixParser = prefixParser;
    this.reservedProperties = reservedProperties;
    this.handlerFactory = handlerFactory;
  }

  private IcechunkRepositoryCatalogHandler newHandler(
      SecurityContext securityContext, String prefix) {
    FeatureConfiguration.enforceFeatureEnabledOrThrow(
        realmConfig, FeatureConfiguration.ENABLE_ICECHUNK_REPOSITORIES);
    PolarisPrincipal principal = validatePrincipal(securityContext);
    String catalogName = prefixParser.prefixToCatalogName(prefix);
    return handlerFactory.createHandler(catalogName, principal);
  }

  @Override
  public Response createIcechunkRepository(
      String prefix,
      String namespace,
      CreateIcechunkRepositoryRequest createIcechunkRepositoryRequest,
      String polarisIcechunkRepositoryAccessDelegation,
      RealmContext realmContext,
      SecurityContext securityContext) {
    IcechunkRepositoryCatalogHandler handler = newHandler(securityContext, prefix);
    TableIdentifier identifier =
        repositoryIdentifier(namespace, createIcechunkRepositoryRequest.getName());
    EntityNameValidator.validateIdentifier(identifier);
    String location = createIcechunkRepositoryRequest.getLocation();
    if (location == null || location.isBlank()) {
      throw new BadRequestException("Icechunk repository location is required");
    }
    if (createIcechunkRepositoryRequest
        .getProperties()
        .containsKey(PolarisEntityConstants.ENTITY_BASE_LOCATION)) {
      throw new BadRequestException(
          "Icechunk repository properties must not contain '%s'; the repository root goes in the "
              + "location field",
          PolarisEntityConstants.ENTITY_BASE_LOCATION);
    }
    Map<String, String> properties =
        reservedProperties.removeReservedProperties(
            createIcechunkRepositoryRequest.getProperties());
    boolean vendCredentials =
        isVendedCredentialsRequested(polarisIcechunkRepositoryAccessDelegation);
    // Create vends read-write credentials, so a refresh must ask for the same access.
    Optional<String> refreshCredentialsEndpoint =
        vendCredentials
            ? Optional.of(
                refreshCredentialsEndpoint(
                    prefix, identifier, IcechunkRepositoryAccessMode.READ_WRITE))
            : Optional.empty();
    LoadIcechunkRepositoryResponse response =
        handler.createIcechunkRepository(
            identifier, location, properties, vendCredentials, refreshCredentialsEndpoint);
    return Response.ok(response).build();
  }

  @Override
  public Response dropIcechunkRepository(
      String prefix,
      String namespace,
      String icechunkRepository,
      RealmContext realmContext,
      SecurityContext securityContext) {
    IcechunkRepositoryCatalogHandler handler = newHandler(securityContext, prefix);
    handler.dropIcechunkRepository(repositoryIdentifier(namespace, icechunkRepository));
    return Response.noContent().build();
  }

  @Override
  public Response listIcechunkRepositories(
      String prefix,
      String namespace,
      String pageToken,
      Integer pageSize,
      RealmContext realmContext,
      SecurityContext securityContext) {
    IcechunkRepositoryCatalogHandler handler = newHandler(securityContext, prefix);
    ListIcechunkRepositoriesResponse response =
        handler.listIcechunkRepositories(
            NamespaceUtils.splitNamespace(namespace, NamespaceUtils.DEFAULT_NAMESPACE_SEPARATOR),
            pageToken,
            pageSize);
    return Response.ok(response).build();
  }

  @Override
  public Response loadIcechunkRepository(
      String prefix,
      String namespace,
      String icechunkRepository,
      String polarisIcechunkRepositoryAccessDelegation,
      String accessMode,
      RealmContext realmContext,
      SecurityContext securityContext) {
    IcechunkRepositoryCatalogHandler handler = newHandler(securityContext, prefix);
    TableIdentifier identifier = repositoryIdentifier(namespace, icechunkRepository);
    boolean vendCredentials =
        isVendedCredentialsRequested(polarisIcechunkRepositoryAccessDelegation);
    IcechunkRepositoryAccessMode mode = IcechunkRepositoryAccessMode.fromQueryValue(accessMode);
    Optional<String> refreshCredentialsEndpoint =
        vendCredentials
            ? Optional.of(refreshCredentialsEndpoint(prefix, identifier, mode))
            : Optional.empty();
    LoadIcechunkRepositoryResponse response =
        handler.loadIcechunkRepository(
            identifier, vendCredentials, mode, refreshCredentialsEndpoint);
    return Response.ok(response).build();
  }

  @Override
  public Response loadIcechunkRepositoryCredentials(
      String prefix,
      String namespace,
      String icechunkRepository,
      String accessMode,
      RealmContext realmContext,
      SecurityContext securityContext) {
    IcechunkRepositoryCatalogHandler handler = newHandler(securityContext, prefix);
    TableIdentifier identifier = repositoryIdentifier(namespace, icechunkRepository);
    IcechunkRepositoryAccessMode mode = IcechunkRepositoryAccessMode.fromQueryValue(accessMode);
    LoadIcechunkRepositoryCredentialsResponse response =
        handler.loadIcechunkRepositoryCredentials(
            identifier, mode, Optional.of(refreshCredentialsEndpoint(prefix, identifier, mode)));
    return Response.ok(response).build();
  }

  private static TableIdentifier repositoryIdentifier(String namespace, String name) {
    return TableIdentifier.of(
        NamespaceUtils.splitNamespace(namespace, NamespaceUtils.DEFAULT_NAMESPACE_SEPARATOR), name);
  }

  /**
   * Returns whether the access delegation header asks for vended credentials. An absent header asks
   * for none; any other mode, such as remote signing, is rejected.
   */
  private static boolean isVendedCredentialsRequested(String accessDelegation) {
    if (accessDelegation == null || accessDelegation.isBlank()) {
      return false;
    }
    if (AccessDelegationMode.fromProtocolValuesList(List.of(accessDelegation))
        .contains(AccessDelegationMode.VENDED_CREDENTIALS)) {
      return true;
    }
    throw new BadRequestException(
        "Unsupported access delegation mode '%s'; Icechunk repositories support only %s",
        accessDelegation, AccessDelegationMode.VENDED_CREDENTIALS.protocolValue());
  }

  /** The credentials endpoint of the repository, relative to the catalog API base URI. */
  private static String refreshCredentialsEndpoint(
      String prefix, TableIdentifier identifier, IcechunkRepositoryAccessMode accessMode) {
    return new PolarisResourcePaths(prefix, NamespaceUtils.DEFAULT_NAMESPACE_SEPARATOR_ENCODED)
            .icechunkRepositoryCredentials(identifier)
        + "?access-mode="
        + accessMode.queryValue();
  }
}
