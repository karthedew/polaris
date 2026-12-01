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

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.AlreadyExistsException;
import org.apache.iceberg.exceptions.BadRequestException;
import org.apache.iceberg.exceptions.NoSuchTableException;
import org.apache.iceberg.rest.requests.CreateNamespaceRequest;
import org.apache.polaris.core.admin.model.Catalog;
import org.apache.polaris.core.admin.model.CatalogProperties;
import org.apache.polaris.core.admin.model.CreateCatalogRequest;
import org.apache.polaris.core.admin.model.FileStorageConfigInfo;
import org.apache.polaris.core.admin.model.PolarisCatalog;
import org.apache.polaris.core.admin.model.StorageConfigInfo;
import org.apache.polaris.service.TestServices;
import org.apache.polaris.service.catalog.icechunk.api.PolarisCatalogIcechunkRepositoryApi;
import org.apache.polaris.service.catalog.icechunk.types.CreateIcechunkRepositoryRequest;
import org.apache.polaris.service.catalog.icechunk.types.IcechunkRepository;
import org.apache.polaris.service.catalog.icechunk.types.ListIcechunkRepositoriesResponse;
import org.apache.polaris.service.catalog.icechunk.types.LoadIcechunkRepositoryResponse;
import org.apache.polaris.service.types.CreateGenericTableRequest;
import org.apache.polaris.service.types.GenericTable;
import org.apache.polaris.service.types.LoadGenericTableResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

public class IcechunkRepositoryCatalogAdapterTest {

  private static final String CATALOG = "test-catalog";
  private static final String NAMESPACE = "ns";
  private static final String CATALOG_LOCATION = "file:///tmp/icechunk-adapter-test";
  private static final String REPO_LOCATION = CATALOG_LOCATION + "/ns/repo";
  private static final TableIdentifier TABLE = TableIdentifier.of(Namespace.of(NAMESPACE), "repo");

  private final TestServices services = newServices(true);

  private static TestServices newServices(boolean icechunkRepositoriesEnabled) {
    TestServices services =
        TestServices.builder()
            .config(
                Map.of(
                    "ENABLE_ICECHUNK_REPOSITORIES",
                    icechunkRepositoriesEnabled,
                    "ALLOW_INSECURE_STORAGE_TYPES",
                    true,
                    "SUPPORTED_CATALOG_STORAGE_TYPES",
                    List.of("FILE", "S3")))
            .build();

    Catalog catalog =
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
                new CreateCatalogRequest(catalog),
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.CREATED.getStatusCode());
    }
    try (Response response =
        services
            .restApi()
            .createNamespace(
                CATALOG,
                CreateNamespaceRequest.builder().withNamespace(Namespace.of(NAMESPACE)).build(),
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    return services;
  }

  private PolarisCatalogIcechunkRepositoryApi api() {
    return IcechunkRepositoryTestApi.of(services);
  }

  private Response create(CreateIcechunkRepositoryRequest request, String accessDelegation) {
    return api()
        .createIcechunkRepository(
            CATALOG,
            NAMESPACE,
            request,
            accessDelegation,
            services.realmContext(),
            services.securityContext());
  }

  private Response load(String accessDelegation, String accessMode) {
    return api()
        .loadIcechunkRepository(
            CATALOG,
            NAMESPACE,
            TABLE.name(),
            accessDelegation,
            accessMode,
            services.realmContext(),
            services.securityContext());
  }

  private Response loadCredentials(String accessMode) {
    return api()
        .loadIcechunkRepositoryCredentials(
            CATALOG,
            NAMESPACE,
            TABLE.name(),
            accessMode,
            services.realmContext(),
            services.securityContext());
  }

  private ListIcechunkRepositoriesResponse list() {
    try (Response response =
        api()
            .listIcechunkRepositories(
                CATALOG,
                NAMESPACE,
                null,
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      return (ListIcechunkRepositoriesResponse) response.getEntity();
    }
  }

  private static CreateIcechunkRepositoryRequest createRequest(
      String name, String location, Map<String, String> properties) {
    return CreateIcechunkRepositoryRequest.builder()
        .setName(name)
        .setLocation(location)
        .setProperties(properties)
        .build();
  }

  /**
   * The resource class is generated from the extension's own spec file, which has to repeat the
   * base path and the security requirement of the Polaris Catalog API.
   */
  @Test
  public void testGeneratedResourceIsUnderCatalogBasePathAndAuthenticated() {
    assertThat(PolarisCatalogIcechunkRepositoryApi.class.getAnnotation(Path.class).value())
        .isEqualTo("/api/catalog/" + IcechunkRepositoryEndpoints.V1_ICECHUNK_REPOSITORIES);
    assertThat(PolarisCatalogIcechunkRepositoryApi.class.getDeclaredMethods())
        .filteredOn(method -> method.getReturnType() == Response.class)
        .hasSize(5)
        .allSatisfy(method ->
            assertThat(method.getAnnotation(RolesAllowed.class)).as(method.getName()).isNotNull());
  }

  @Test
  public void testCrudThroughApi() {
    try (Response response =
        create(createRequest(TABLE.name(), REPO_LOCATION, Map.of("owner", "alice")), null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      LoadIcechunkRepositoryResponse created =
          (LoadIcechunkRepositoryResponse) response.getEntity();
      assertThat(created.getRepository())
          .isEqualTo(
              new IcechunkRepository(TABLE.name(), REPO_LOCATION + "/", Map.of("owner", "alice")));
      assertThat(created.getStorageAccessConfigs()).isEmpty();
    }

    try (Response response = load(null, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      LoadIcechunkRepositoryResponse loaded = (LoadIcechunkRepositoryResponse) response.getEntity();
      // The location is a field of the repository, never one of its properties.
      assertThat(loaded.getRepository())
          .isEqualTo(
              new IcechunkRepository(TABLE.name(), REPO_LOCATION + "/", Map.of("owner", "alice")));
      assertThat(loaded.getStorageAccessConfigs()).isEmpty();
    }

    assertThat(list().getIdentifiers()).containsExactly(TABLE);

    try (Response response =
        api()
            .dropIcechunkRepository(
                CATALOG,
                NAMESPACE,
                TABLE.name(),
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.NO_CONTENT.getStatusCode());
    }
    assertThatThrownBy(() -> load(null, null))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessage("Generic table does not exist: %s", TABLE);
    assertThat(list().getIdentifiers()).isEmpty();
  }

  @Test
  public void testFeatureDisabled() {
    TestServices disabled = newServices(false);
    PolarisCatalogIcechunkRepositoryApi api = IcechunkRepositoryTestApi.of(disabled);
    String message = "Feature not enabled: ENABLE_ICECHUNK_REPOSITORIES";

    assertThatThrownBy(() ->
            api.listIcechunkRepositories(
                CATALOG,
                NAMESPACE,
                null,
                null,
                disabled.realmContext(),
                disabled.securityContext()))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage(message);
    assertThatThrownBy(() ->
            api.createIcechunkRepository(
                CATALOG,
                NAMESPACE,
                createRequest(TABLE.name(), REPO_LOCATION, Map.of()),
                null,
                disabled.realmContext(),
                disabled.securityContext()))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage(message);
    assertThatThrownBy(() ->
            api.loadIcechunkRepository(
                CATALOG,
                NAMESPACE,
                TABLE.name(),
                null,
                null,
                disabled.realmContext(),
                disabled.securityContext()))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage(message);
    assertThatThrownBy(() ->
            api.loadIcechunkRepositoryCredentials(
                CATALOG,
                NAMESPACE,
                TABLE.name(),
                null,
                disabled.realmContext(),
                disabled.securityContext()))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage(message);
    assertThatThrownBy(() ->
            api.dropIcechunkRepository(
                CATALOG,
                NAMESPACE,
                TABLE.name(),
                disabled.realmContext(),
                disabled.securityContext()))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage(message);
  }

  @Test
  public void testRepositoryIsStoredAsGenericTableOfIcechunkFormat() {
    try (Response response = create(createRequest(TABLE.name(), REPO_LOCATION, Map.of()), null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }

    try (Response response = loadGenericTable(TABLE.name())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      GenericTable table = ((LoadGenericTableResponse) response.getEntity()).getTable();
      assertThat(table.getFormat()).isEqualTo(IcechunkRepositoryCatalog.FORMAT);
      assertThat(table.getBaseLocation()).isEqualTo(REPO_LOCATION + "/");
    }
  }

  @Test
  public void testGenericTableOfAnotherFormatIsNotARepository() {
    try (Response response =
        services
            .genericTableApi()
            .createGenericTable(
                CATALOG,
                NAMESPACE,
                CreateGenericTableRequest.builder()
                    .setName(TABLE.name())
                    .setFormat("delta")
                    .setBaseLocation(REPO_LOCATION)
                    .build(),
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    String message = "Generic table does not exist: %s".formatted(TABLE);

    assertThat(list().getIdentifiers()).isEmpty();
    assertThatThrownBy(() -> load(null, null))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessage(message);
    assertThatThrownBy(() -> loadCredentials(null))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessage(message);
    assertThatThrownBy(() ->
            api()
                .dropIcechunkRepository(
                    CATALOG,
                    NAMESPACE,
                    TABLE.name(),
                    services.realmContext(),
                    services.securityContext()))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessage(message);
    // The name is taken, and the other table is left alone.
    assertThatThrownBy(() -> create(createRequest(TABLE.name(), REPO_LOCATION, Map.of()), null))
        .isInstanceOf(AlreadyExistsException.class);
    try (Response response = loadGenericTable(TABLE.name())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
  }

  private Response loadGenericTable(String name) {
    return services
        .genericTableApi()
        .loadGenericTable(
            CATALOG, NAMESPACE, name, null, services.realmContext(), services.securityContext());
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" "})
  public void testCreateRequiresLocation(String location) {
    assertThatThrownBy(() -> create(createRequest(TABLE.name(), location, Map.of()), null))
        .isInstanceOf(BadRequestException.class)
        .hasMessage("Icechunk repository location is required");
    assertThat(list().getIdentifiers()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"bad/name", "..", " repo"})
  public void testCreateRejectsInvalidName(String name) {
    assertThatThrownBy(() -> create(createRequest(name, REPO_LOCATION, Map.of()), null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageStartingWith("Entity name must not");
    assertThat(list().getIdentifiers()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"write", "READ", "read_write", "read,read-write"})
  public void testUnknownAccessModeIsRejected(String accessMode) {
    try (Response response = create(createRequest(TABLE.name(), REPO_LOCATION, Map.of()), null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    String message =
        "Unsupported access-mode '%s'; supported values are 'read' and 'read-write'"
            .formatted(accessMode);

    assertThatThrownBy(() -> load("vended-credentials", accessMode))
        .isInstanceOf(BadRequestException.class)
        .hasMessage(message);
    assertThatThrownBy(() -> loadCredentials(accessMode))
        .isInstanceOf(BadRequestException.class)
        .hasMessage(message);
  }

  @ParameterizedTest
  @ValueSource(strings = {"remote-signing", "unknown"})
  public void testUnsupportedAccessDelegationModeIsRejected(String accessDelegation) {
    String message =
        "Unsupported access delegation mode '%s'; Icechunk repositories support only vended-credentials"
            .formatted(accessDelegation);

    assertThatThrownBy(
            () -> create(createRequest(TABLE.name(), REPO_LOCATION, Map.of()), accessDelegation))
        .isInstanceOf(BadRequestException.class)
        .hasMessage(message);
    assertThat(list().getIdentifiers()).isEmpty();

    try (Response response = create(createRequest(TABLE.name(), REPO_LOCATION, Map.of()), null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    assertThatThrownBy(() -> load(accessDelegation, null))
        .isInstanceOf(BadRequestException.class)
        .hasMessage(message);
  }
}
