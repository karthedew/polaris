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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.AlreadyExistsException;
import org.apache.iceberg.exceptions.BadRequestException;
import org.apache.iceberg.exceptions.ForbiddenException;
import org.apache.iceberg.exceptions.NamespaceNotEmptyException;
import org.apache.iceberg.exceptions.NoSuchNamespaceException;
import org.apache.iceberg.exceptions.NoSuchTableException;
import org.apache.iceberg.rest.requests.CreateNamespaceRequest;
import org.apache.polaris.core.admin.model.Catalog;
import org.apache.polaris.core.admin.model.CatalogProperties;
import org.apache.polaris.core.admin.model.CreateCatalogRequest;
import org.apache.polaris.core.admin.model.FileStorageConfigInfo;
import org.apache.polaris.core.admin.model.PolarisCatalog;
import org.apache.polaris.core.admin.model.StorageConfigInfo;
import org.apache.polaris.service.TestServices;
import org.apache.polaris.service.catalog.icechunk.types.CreateIcechunkRepositoryRequest;
import org.apache.polaris.service.catalog.icechunk.types.ListIcechunkRepositoriesResponse;
import org.apache.polaris.service.catalog.icechunk.types.LoadIcechunkRepositoryResponse;
import org.apache.polaris.service.types.CreateGenericTableRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Exercises the catalog rules of Icechunk repositories through the API, on an in-memory store. */
public class IcechunkRepositoryCatalogTest {

  private static final String CATALOG = "test-catalog";
  private static final String NAMESPACE = "ns";
  private static final String CATALOG_LOCATION = "file:///tmp/icechunk-catalog-test";
  private static final String NS_LOCATION = CATALOG_LOCATION + "/ns/";
  private static final TableIdentifier REPO = TableIdentifier.of(Namespace.of(NAMESPACE), "repo");

  private TestServices services;

  @BeforeEach
  public void before() {
    services =
        TestServices.builder()
            .config(
                Map.of(
                    "ENABLE_ICECHUNK_REPOSITORIES",
                    true,
                    "ALLOW_INSECURE_STORAGE_TYPES",
                    true,
                    "SUPPORTED_CATALOG_STORAGE_TYPES",
                    List.of("FILE")))
            .build();
    createCatalog(CATALOG, CATALOG_LOCATION, Map.of());
  }

  private void createCatalog(String name, String location, Map<String, String> properties) {
    CatalogProperties catalogProperties = new CatalogProperties(location);
    catalogProperties.putAll(properties);
    Catalog catalog =
        PolarisCatalog.builder()
            .setType(Catalog.TypeEnum.INTERNAL)
            .setName(name)
            .setProperties(catalogProperties)
            .setStorageConfigInfo(
                FileStorageConfigInfo.builder(StorageConfigInfo.StorageTypeEnum.FILE)
                    .setAllowedLocations(List.of(location))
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
                name,
                CreateNamespaceRequest.builder().withNamespace(Namespace.of(NAMESPACE)).build(),
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
  }

  private String create(String catalog, String name, String location) {
    try (Response response =
        IcechunkRepositoryTestApi.of(services)
            .createIcechunkRepository(
                catalog,
                NAMESPACE,
                CreateIcechunkRepositoryRequest.builder()
                    .setName(name)
                    .setLocation(location)
                    .build(),
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      return ((LoadIcechunkRepositoryResponse) response.getEntity()).getRepository().getLocation();
    }
  }

  private String create(String name, String location) {
    return create(CATALOG, name, location);
  }

  private ListIcechunkRepositoriesResponse list(String namespace, String pageToken, Integer size) {
    try (Response response =
        IcechunkRepositoryTestApi.of(services)
            .listIcechunkRepositories(
                CATALOG,
                namespace,
                pageToken,
                size,
                services.realmContext(),
                services.securityContext())) {
      return (ListIcechunkRepositoriesResponse) response.getEntity();
    }
  }

  private void createGenericTable(String name, String format, String location) {
    try (Response response =
        services
            .genericTableApi()
            .createGenericTable(
                CATALOG,
                NAMESPACE,
                CreateGenericTableRequest.builder()
                    .setName(name)
                    .setFormat(format)
                    .setBaseLocation(location)
                    .build(),
                null,
                services.realmContext(),
                services.securityContext())) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
  }

  @Test
  public void testLoadAndDropNonExistentRepository() {
    String message = "Generic table does not exist: %s".formatted(REPO);

    assertThatThrownBy(() ->
            IcechunkRepositoryTestApi.of(services)
                .loadIcechunkRepository(
                    CATALOG,
                    NAMESPACE,
                    REPO.name(),
                    null,
                    null,
                    services.realmContext(),
                    services.securityContext()))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessage(message);
    assertThatThrownBy(() ->
            IcechunkRepositoryTestApi.of(services)
                .dropIcechunkRepository(
                    CATALOG,
                    NAMESPACE,
                    REPO.name(),
                    services.realmContext(),
                    services.securityContext()))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessage(message);
  }

  @Test
  public void testCreateRejectsExistingRepository() {
    create(REPO.name(), NS_LOCATION + "repo");

    assertThatThrownBy(() -> create(REPO.name(), NS_LOCATION + "elsewhere"))
        .isInstanceOf(AlreadyExistsException.class)
        .hasMessage("Generic table already exists: %s", REPO);
  }

  /** Pages are filled with repositories only, although other Generic Tables lie in between. */
  @Test
  public void testPaginatedListSkipsOtherGenericTables() {
    List<TableIdentifier> repositories = new ArrayList<>();
    for (int i = 0; i < 5; i++) {
      create("repo" + i, NS_LOCATION + "repo" + i);
      repositories.add(TableIdentifier.of(Namespace.of(NAMESPACE), "repo" + i));
      createGenericTable("other" + i, "delta", NS_LOCATION + "other" + i);
    }

    assertThat(list(NAMESPACE, null, null).getIdentifiers())
        .containsExactlyInAnyOrderElementsOf(repositories);

    List<TableIdentifier> allPages = new ArrayList<>();
    ListIcechunkRepositoriesResponse page1 = list(NAMESPACE, null, 2);
    assertThat(page1.getIdentifiers()).hasSize(2);
    assertThat(page1.getNextPageToken()).isNotEmpty();
    ListIcechunkRepositoriesResponse page2 = list(NAMESPACE, page1.getNextPageToken(), 2);
    assertThat(page2.getIdentifiers()).hasSize(2);
    assertThat(page2.getNextPageToken()).isNotEmpty();
    ListIcechunkRepositoriesResponse page3 = list(NAMESPACE, page2.getNextPageToken(), 2);
    assertThat(page3.getIdentifiers()).hasSize(1);
    assertThat(page3.getNextPageToken()).isNull();
    allPages.addAll(page1.getIdentifiers());
    allPages.addAll(page2.getIdentifiers());
    allPages.addAll(page3.getIdentifiers());
    assertThat(allPages).containsExactlyInAnyOrderElementsOf(repositories);
  }

  @Test
  public void testListInNonExistentNamespace() {
    assertThatThrownBy(() -> list("missing", null, null))
        .isInstanceOf(NoSuchNamespaceException.class)
        .hasMessage("Namespace does not exist: missing");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "file:///tmp/other-root/ns/repo",
        "file:///tmp/icechunk-catalog-test-other/ns/repo",
        // Inside the allowed locations, but outside the namespace location
        "file:///tmp/icechunk-catalog-test/elsewhere/repo"
      })
  public void testCreateRejectsLocationOutsideNamespace(String location) {
    assertThatThrownBy(() -> create(REPO.name(), location)).isInstanceOf(ForbiddenException.class);
    assertThat(list(NAMESPACE, null, null).getIdentifiers()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    // Equal to an existing table, parent of it, child of it
    "icechunk, a/repo",
    "icechunk, a/repo/",
    "icechunk, a",
    "icechunk, a/repo/child",
    // The same against a Generic Table of another format
    "delta, a/repo",
    "delta, a",
    "delta, a/repo/child"
  })
  public void testCreateRejectsOverlappingLocation(String existingFormat, String relativeLocation) {
    if (existingFormat.equals(IcechunkRepositoryCatalog.FORMAT)) {
      create("existing", NS_LOCATION + "a/repo");
    } else {
      createGenericTable("existing", existingFormat, NS_LOCATION + "a/repo");
    }

    assertThatThrownBy(() -> create(REPO.name(), NS_LOCATION + relativeLocation))
        .isInstanceOf(ForbiddenException.class)
        .hasMessageContaining("conflicts with existing table or namespace");
  }

  @Test
  public void testSiblingSharingOnlyStringPrefixIsAccepted() {
    create(REPO.name(), NS_LOCATION + "repo");

    assertThat(create("repo-other", NS_LOCATION + "repo-other"))
        .isEqualTo(NS_LOCATION + "repo-other/");
  }

  @Test
  public void testTableLocationOverlapAllowedByCatalog() {
    String catalog = "overlap-catalog";
    String location = "file:///tmp/icechunk-catalog-test-overlap";
    createCatalog(
        catalog, location, Map.of("polaris.config.allow.overlapping.table.location", "true"));
    create(catalog, "existing", location + "/ns/a/repo");

    assertThat(create(catalog, REPO.name(), location + "/ns/a/repo/child"))
        .isEqualTo(location + "/ns/a/repo/child/");
  }

  @Test
  public void testClientSpecifiedTableLocationDisabled() {
    String catalog = "no-client-location-catalog";
    String location = "file:///tmp/icechunk-catalog-test-no-client-location";
    createCatalog(
        catalog, location, Map.of("polaris.config.allow.client-specified.table.location", "false"));

    assertThatThrownBy(() -> create(catalog, REPO.name(), location + "/ns/repo"))
        .isInstanceOf(BadRequestException.class)
        .hasMessage(
            "Catalog %s does not allow client-specified table locations "
                + "(ALLOW_CLIENT_SPECIFIED_TABLE_LOCATION), but an Icechunk repository requires one",
            catalog);
  }

  @Test
  public void testNamespaceWithRepositoryCannotBeDropped() {
    create(REPO.name(), NS_LOCATION + "repo");

    assertThatThrownBy(() ->
            services
                .restApi()
                .dropNamespace(
                    CATALOG, NAMESPACE, null, services.realmContext(), services.securityContext()))
        .isInstanceOf(NamespaceNotEmptyException.class);
  }
}
