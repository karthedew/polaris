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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.ForbiddenException;
import org.apache.iceberg.rest.requests.CreateNamespaceRequest;
import org.apache.polaris.core.admin.model.Catalog;
import org.apache.polaris.core.admin.model.CatalogProperties;
import org.apache.polaris.core.admin.model.CreateCatalogRequest;
import org.apache.polaris.core.admin.model.FileStorageConfigInfo;
import org.apache.polaris.core.admin.model.PolarisCatalog;
import org.apache.polaris.core.admin.model.StorageConfigInfo;
import org.apache.polaris.core.auth.PolarisAuthorizer;
import org.apache.polaris.core.auth.PolarisAuthorizerImpl;
import org.apache.polaris.core.auth.PolarisPrincipal;
import org.apache.polaris.core.auth.PolarisPrincipalAttributes;
import org.apache.polaris.core.collection.ImmutableAttributeMap;
import org.apache.polaris.core.entity.CatalogRoleEntity;
import org.apache.polaris.core.entity.PolarisEntity;
import org.apache.polaris.core.entity.PolarisEntitySubType;
import org.apache.polaris.core.entity.PolarisEntityType;
import org.apache.polaris.core.entity.PolarisPrivilege;
import org.apache.polaris.core.entity.PrincipalEntity;
import org.apache.polaris.core.entity.PrincipalRoleEntity;
import org.apache.polaris.core.persistence.dao.entity.BaseResult;
import org.apache.polaris.service.TestServices;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Exercises the Icechunk repository operations with persisted grants and the built-in authorizer. A
 * repository is a Generic Table, so the table privileges apply.
 */
class IcechunkRepositoryCatalogHandlerAuthzTest {

  private static final String CATALOG = "authz-catalog";
  private static final String CATALOG_LOCATION = "file:///tmp/icechunk-authz-test";
  private static final Namespace NS = Namespace.of("ns");
  private static final TableIdentifier REPO = TableIdentifier.of(NS, "repo");
  private static final TableIdentifier OTHER_REPO = TableIdentifier.of(NS, "other");
  private static final TableIdentifier NEW_REPO = TableIdentifier.of(NS, "new");

  enum Operation {
    LIST,
    CREATE,
    CREATE_WITH_WRITE_DELEGATION,
    LOAD,
    LOAD_WITH_READ_DELEGATION,
    LOAD_WITH_WRITE_DELEGATION,
    LOAD_READ_CREDENTIALS,
    LOAD_READ_WRITE_CREDENTIALS,
    DROP
  }

  private TestServices services;
  private PolarisEntity catalog;
  private PolarisEntity namespace;
  private PolarisEntity role;
  private PolarisPrincipal caller;

  @BeforeEach
  void bootstrap() {
    services =
        TestServices.builder()
            .config(
                Map.of(
                    "ALLOW_INSECURE_STORAGE_TYPES",
                    true,
                    "SUPPORTED_CATALOG_STORAGE_TYPES",
                    List.of("FILE")))
            .build();
    Catalog catalogObject =
        PolarisCatalog.builder()
            .setType(Catalog.TypeEnum.INTERNAL)
            .setName(CATALOG)
            .setProperties(new CatalogProperties(CATALOG_LOCATION))
            .setStorageConfigInfo(
                FileStorageConfigInfo.builder(StorageConfigInfo.StorageTypeEnum.FILE)
                    .setAllowedLocations(List.of(CATALOG_LOCATION))
                    .build())
            .build();
    try (Response response =
        services
            .catalogsApi()
            .createCatalog(
                new CreateCatalogRequest(catalogObject),
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.CREATED.getStatusCode());
    }
    try (Response response =
        services
            .restApi()
            .createNamespace(
                CATALOG,
                CreateNamespaceRequest.builder().withNamespace(NS).build(),
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    catalog = read(null, PolarisEntityType.CATALOG, CATALOG);
    namespace = read(List.of(catalog), PolarisEntityType.NAMESPACE, NS.toString());

    var context = services.newCallContext().getPolarisCallContext();
    var metaStoreManager = services.metaStoreManager();
    var principal =
        metaStoreManager
            .createPrincipal(context, new PrincipalEntity.Builder().setName("repo-user").build())
            .getPrincipal();
    var principalRole =
        new PrincipalRoleEntity.Builder()
            .setName("repo-users")
            .setId(metaStoreManager.generateNewEntityId(context).getId())
            .setCreateTimestamp(System.currentTimeMillis())
            .build();
    assertSuccess(metaStoreManager.createEntityIfNotExists(context, null, principalRole));
    role =
        new CatalogRoleEntity.Builder()
            .setName("repo-role")
            .setId(metaStoreManager.generateNewEntityId(context).getId())
            .setCreateTimestamp(System.currentTimeMillis())
            .setCatalogId(catalog.getId())
            .setParentId(catalog.getId())
            .build();
    assertSuccess(
        metaStoreManager.createEntityIfNotExists(
            context, PolarisEntity.toCoreList(List.of(catalog)), role));
    assertSuccess(
        metaStoreManager.grantUsageOnRoleToGrantee(context, null, principalRole, principal));
    assertSuccess(
        metaStoreManager.grantUsageOnRoleToGrantee(context, catalog, role, principalRole));
    caller =
        PolarisPrincipal.of(
            principal.getName(),
            ImmutableAttributeMap.builder()
                .put(PolarisPrincipalAttributes.PRINCIPAL_ENTITY_ATTRIBUTE_KEY, principal)
                .build(),
            Set.of(principalRole.getName()));

    for (TableIdentifier identifier : List.of(REPO, OTHER_REPO)) {
      handler(services.principal(), IcechunkRepositoryTestApi.allowAllAuthorizer())
          .createIcechunkRepository(
              identifier, location(identifier), Map.of(), false, Optional.empty());
    }
  }

  @ParameterizedTest
  @EnumSource(Operation.class)
  void operationIsDeniedWithoutPrivilege(Operation operation) {
    assertThatThrownBy(() -> run(operation, REPO)).isInstanceOf(ForbiddenException.class);
  }

  @ParameterizedTest
  @MethodSource("catalogPrivileges")
  void catalogPrivilegesAuthorizeTheirOperations(
      Operation operation, Set<PolarisPrivilege> privileges, boolean allowed) {
    privileges.forEach(privilege -> grant(List.of(catalog), catalog, privilege));
    assertOutcome(operation, REPO, allowed);
  }

  static Stream<Arguments> catalogPrivileges() {
    return Stream.of(
        allowed(Operation.LIST, PolarisPrivilege.TABLE_LIST),
        allowed(Operation.LIST, PolarisPrivilege.TABLE_READ_DATA),
        allowed(Operation.LIST, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.LIST, PolarisPrivilege.NAMESPACE_LIST),
        allowed(Operation.CREATE, PolarisPrivilege.TABLE_CREATE),
        allowed(Operation.CREATE, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.CREATE, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.CREATE, PolarisPrivilege.TABLE_LIST),
        denied(Operation.CREATE, PolarisPrivilege.TABLE_WRITE_DATA),
        // Creating is not enough: the vended credentials can write.
        Arguments.of(
            Operation.CREATE_WITH_WRITE_DELEGATION,
            Set.of(PolarisPrivilege.TABLE_CREATE, PolarisPrivilege.TABLE_WRITE_DATA),
            true),
        allowed(Operation.CREATE_WITH_WRITE_DELEGATION, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.CREATE_WITH_WRITE_DELEGATION, PolarisPrivilege.TABLE_CREATE),
        denied(Operation.CREATE_WITH_WRITE_DELEGATION, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.LOAD, PolarisPrivilege.TABLE_READ_PROPERTIES),
        allowed(Operation.LOAD, PolarisPrivilege.TABLE_READ_DATA),
        allowed(Operation.LOAD, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.LOAD, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.LOAD, PolarisPrivilege.TABLE_LIST),
        allowed(Operation.LOAD_WITH_READ_DELEGATION, PolarisPrivilege.TABLE_READ_DATA),
        allowed(Operation.LOAD_WITH_READ_DELEGATION, PolarisPrivilege.TABLE_WRITE_DATA),
        allowed(Operation.LOAD_WITH_READ_DELEGATION, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.LOAD_WITH_READ_DELEGATION, PolarisPrivilege.TABLE_READ_PROPERTIES),
        denied(Operation.LOAD_WITH_READ_DELEGATION, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.LOAD_WITH_WRITE_DELEGATION, PolarisPrivilege.TABLE_WRITE_DATA),
        allowed(Operation.LOAD_WITH_WRITE_DELEGATION, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        // Read access never turns into write credentials.
        denied(Operation.LOAD_WITH_WRITE_DELEGATION, PolarisPrivilege.TABLE_READ_DATA),
        denied(Operation.LOAD_WITH_WRITE_DELEGATION, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.LOAD_READ_CREDENTIALS, PolarisPrivilege.TABLE_READ_DATA),
        allowed(Operation.LOAD_READ_CREDENTIALS, PolarisPrivilege.TABLE_WRITE_DATA),
        allowed(Operation.LOAD_READ_CREDENTIALS, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.LOAD_READ_CREDENTIALS, PolarisPrivilege.TABLE_READ_PROPERTIES),
        denied(Operation.LOAD_READ_CREDENTIALS, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.LOAD_READ_WRITE_CREDENTIALS, PolarisPrivilege.TABLE_WRITE_DATA),
        allowed(Operation.LOAD_READ_WRITE_CREDENTIALS, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.LOAD_READ_WRITE_CREDENTIALS, PolarisPrivilege.TABLE_READ_DATA),
        denied(Operation.LOAD_READ_WRITE_CREDENTIALS, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.DROP, PolarisPrivilege.TABLE_DROP),
        allowed(Operation.DROP, PolarisPrivilege.TABLE_FULL_METADATA),
        allowed(Operation.DROP, PolarisPrivilege.CATALOG_MANAGE_CONTENT),
        denied(Operation.DROP, PolarisPrivilege.TABLE_WRITE_DATA));
  }

  /** A grant on one repository authorizes that repository only. */
  @ParameterizedTest
  @MethodSource("repositoryPrivileges")
  void repositoryPrivilegesApplyToThatRepositoryOnly(
      Operation operation, PolarisPrivilege privilege) {
    grant(List.of(catalog, namespace), repository(REPO), privilege);

    assertOutcome(operation, REPO, true);
    assertOutcome(operation, OTHER_REPO, false);
  }

  static Stream<Arguments> repositoryPrivileges() {
    return Stream.of(
        Arguments.of(Operation.LOAD, PolarisPrivilege.TABLE_READ_PROPERTIES),
        Arguments.of(Operation.LOAD_READ_CREDENTIALS, PolarisPrivilege.TABLE_READ_DATA),
        Arguments.of(Operation.LOAD_READ_WRITE_CREDENTIALS, PolarisPrivilege.TABLE_WRITE_DATA),
        Arguments.of(Operation.DROP, PolarisPrivilege.TABLE_DROP));
  }

  @Test
  void readDataOnRepositoryDoesNotVendWriteCredentials() {
    grant(List.of(catalog, namespace), repository(REPO), PolarisPrivilege.TABLE_READ_DATA);

    assertOutcome(Operation.LOAD_READ_CREDENTIALS, REPO, true);
    assertOutcome(Operation.LOAD_READ_WRITE_CREDENTIALS, REPO, false);
    assertOutcome(Operation.LOAD_WITH_WRITE_DELEGATION, REPO, false);
  }

  private static Arguments allowed(Operation operation, PolarisPrivilege privilege) {
    return Arguments.of(operation, Set.of(privilege), true);
  }

  private static Arguments denied(Operation operation, PolarisPrivilege privilege) {
    return Arguments.of(operation, Set.of(privilege), false);
  }

  private void assertOutcome(Operation operation, TableIdentifier identifier, boolean allowed) {
    if (allowed) {
      run(operation, identifier);
    } else {
      assertThatThrownBy(() -> run(operation, identifier)).isInstanceOf(ForbiddenException.class);
    }
  }

  private void run(Operation operation, TableIdentifier identifier) {
    IcechunkRepositoryCatalogHandler handler = handler(caller, new PolarisAuthorizerImpl());
    switch (operation) {
      case LIST -> handler.listIcechunkRepositories(NS, null, null);
      case CREATE ->
          handler.createIcechunkRepository(
              NEW_REPO, location(NEW_REPO), Map.of(), false, Optional.empty());
      case CREATE_WITH_WRITE_DELEGATION ->
          handler.createIcechunkRepository(
              NEW_REPO, location(NEW_REPO), Map.of(), true, Optional.empty());
      case LOAD ->
          handler.loadIcechunkRepository(
              identifier, false, IcechunkRepositoryAccessMode.READ, Optional.empty());
      case LOAD_WITH_READ_DELEGATION ->
          handler.loadIcechunkRepository(
              identifier, true, IcechunkRepositoryAccessMode.READ, Optional.empty());
      case LOAD_WITH_WRITE_DELEGATION ->
          handler.loadIcechunkRepository(
              identifier, true, IcechunkRepositoryAccessMode.READ_WRITE, Optional.empty());
      case LOAD_READ_CREDENTIALS ->
          handler.loadIcechunkRepositoryCredentials(
              identifier, IcechunkRepositoryAccessMode.READ, Optional.empty());
      case LOAD_READ_WRITE_CREDENTIALS ->
          handler.loadIcechunkRepositoryCredentials(
              identifier, IcechunkRepositoryAccessMode.READ_WRITE, Optional.empty());
      case DROP -> handler.dropIcechunkRepository(identifier);
    }
  }

  private IcechunkRepositoryCatalogHandler handler(
      PolarisPrincipal principal, PolarisAuthorizer authorizer) {
    return ImmutableIcechunkRepositoryCatalogHandler.builder()
        .catalogName(CATALOG)
        .polarisPrincipal(principal)
        .callContext(services.newCallContext())
        .resolutionManifestFactory(services.resolutionManifestFactory())
        .metaStoreManager(services.metaStoreManager())
        .authorizer(authorizer)
        .storageAccessConfigProvider(services.storageAccessConfigProvider())
        .build();
  }

  private static String location(TableIdentifier identifier) {
    return CATALOG_LOCATION + "/ns/" + identifier.name();
  }

  private PolarisEntity repository(TableIdentifier identifier) {
    return read(List.of(catalog, namespace), PolarisEntityType.TABLE_LIKE, identifier.name());
  }

  private PolarisEntity read(List<PolarisEntity> parents, PolarisEntityType type, String name) {
    var result =
        services
            .metaStoreManager()
            .readEntityByName(
                services.newCallContext().getPolarisCallContext(),
                parents == null ? null : PolarisEntity.toCoreList(parents),
                type,
                PolarisEntitySubType.ANY_SUBTYPE,
                name);
    assertSuccess(result);
    return new PolarisEntity(result.getEntity());
  }

  private void grant(
      List<PolarisEntity> parents, PolarisEntity target, PolarisPrivilege privilege) {
    assertSuccess(
        services
            .metaStoreManager()
            .grantPrivilegeOnSecurableToRole(
                services.newCallContext().getPolarisCallContext(),
                role,
                PolarisEntity.toCoreList(parents),
                target,
                privilege));
  }

  private static void assertSuccess(BaseResult result) {
    assertThat(result.isSuccess()).as("%s", result).isTrue();
  }
}
