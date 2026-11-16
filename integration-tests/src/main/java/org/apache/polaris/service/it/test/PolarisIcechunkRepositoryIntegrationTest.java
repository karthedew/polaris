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
package org.apache.polaris.service.it.test;

import static jakarta.ws.rs.core.Response.Status.BAD_REQUEST;
import static jakarta.ws.rs.core.Response.Status.CONFLICT;
import static jakarta.ws.rs.core.Response.Status.FORBIDDEN;
import static jakarta.ws.rs.core.Response.Status.NOT_FOUND;
import static jakarta.ws.rs.core.Response.Status.OK;
import static org.apache.polaris.service.it.env.PolarisClient.polarisClient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.iceberg.Schema;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.AlreadyExistsException;
import org.apache.iceberg.exceptions.NamespaceNotEmptyException;
import org.apache.iceberg.exceptions.NoSuchTableException;
import org.apache.iceberg.rest.RESTCatalog;
import org.apache.iceberg.rest.responses.ConfigResponse;
import org.apache.iceberg.rest.responses.ErrorResponse;
import org.apache.iceberg.types.Types;
import org.apache.polaris.core.admin.model.Catalog;
import org.apache.polaris.core.admin.model.CatalogProperties;
import org.apache.polaris.core.admin.model.FileStorageConfigInfo;
import org.apache.polaris.core.admin.model.GrantResource;
import org.apache.polaris.core.admin.model.PolarisCatalog;
import org.apache.polaris.core.admin.model.PrincipalWithCredentials;
import org.apache.polaris.core.admin.model.StorageConfigInfo;
import org.apache.polaris.core.admin.model.TableGrant;
import org.apache.polaris.core.admin.model.TablePrivilege;
import org.apache.polaris.core.config.FeatureConfiguration;
import org.apache.polaris.core.entity.PolarisEntityConstants;
import org.apache.polaris.core.rest.IcechunkRepositoryEndpoints;
import org.apache.polaris.service.it.env.CatalogApi;
import org.apache.polaris.service.it.env.ClientPrincipal;
import org.apache.polaris.service.it.env.IcebergHelper;
import org.apache.polaris.service.it.env.IcechunkRepositoryApi;
import org.apache.polaris.service.it.env.IntegrationTestsHelper;
import org.apache.polaris.service.it.env.ManagementApi;
import org.apache.polaris.service.it.env.PolarisApiEndpoints;
import org.apache.polaris.service.it.env.PolarisClient;
import org.apache.polaris.service.it.ext.PolarisIntegrationTestExtension;
import org.apache.polaris.service.types.CreateIcechunkRepositoryRequest;
import org.apache.polaris.service.types.IcechunkRepository;
import org.apache.polaris.service.types.ListIcechunkRepositoriesResponse;
import org.apache.polaris.service.types.LoadIcechunkRepositoryResponse;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the Icechunk repository REST API over HTTP, with a catalog on the local filesystem.
 *
 * @implSpec This test expects the server to be configured with {@link
 *     FeatureConfiguration#ENABLE_ICECHUNK_REPOSITORIES} set to {@code true}.
 */
@ExtendWith(PolarisIntegrationTestExtension.class)
public class PolarisIcechunkRepositoryIntegrationTest {
  private static final Namespace NS1 = Namespace.of("ns1");
  private static final TableIdentifier REPO = TableIdentifier.of(NS1, "repo");
  private static final TableIdentifier ICEBERG_TABLE = TableIdentifier.of(NS1, "tbl");
  private static final Schema SCHEMA =
      new Schema(Types.NestedField.required(1, "id", Types.LongType.get()));
  private static final String VENDED_CREDENTIALS = "vended-credentials";

  private static ClientPrincipal adminPrincipal;
  private static PolarisApiEndpoints endpoints;
  private static PolarisClient client;
  private static String baseLocation;

  private String adminToken;
  private ManagementApi managementApi;
  private CatalogApi catalogApi;
  private IcechunkRepositoryApi icechunkRepositoryApi;
  private RESTCatalog restCatalog;
  private String currentCatalogName;
  private String catalogBaseLocation;

  @BeforeAll
  static void setup(
      PolarisApiEndpoints apiEndpoints, ClientPrincipal admin, @TempDir Path tempDir) {
    adminPrincipal = admin;
    endpoints = apiEndpoints;
    client = polarisClient(endpoints);
    URI tempDirURI = IntegrationTestsHelper.getTemporaryDirectory(tempDir);
    baseLocation = stripTrailingSlash(tempDirURI.toString());
  }

  @AfterAll
  static void close() throws Exception {
    client.close();
  }

  @BeforeEach
  public void before(TestInfo testInfo) {
    adminToken = client.obtainToken(adminPrincipal);
    managementApi = client.managementApi(adminToken);

    String principalName = client.newEntityName("snowman-icechunk");
    String principalRoleName = client.newEntityName("icechunk-admin");
    PrincipalWithCredentials principal =
        managementApi.createPrincipalWithRole(principalName, principalRoleName);
    String principalToken = client.obtainToken(principal);
    catalogApi = client.catalogApi(principalToken);
    icechunkRepositoryApi = client.icechunkRepositoryApi(principalToken);

    Method method = testInfo.getTestMethod().orElseThrow();
    currentCatalogName = client.newEntityName(method.getName());
    catalogBaseLocation = baseLocation + "/" + currentCatalogName;
    Catalog catalog =
        PolarisCatalog.builder()
            .setType(Catalog.TypeEnum.INTERNAL)
            .setName(currentCatalogName)
            .setProperties(
                CatalogProperties.builder(catalogBaseLocation)
                    .addProperty(
                        FeatureConfiguration.LIST_PAGINATION_ENABLED.catalogConfig(), "true")
                    .build())
            .setStorageConfigInfo(
                FileStorageConfigInfo.builder()
                    .setStorageType(StorageConfigInfo.StorageTypeEnum.FILE)
                    .setAllowedLocations(List.of(catalogBaseLocation))
                    .build())
            .build();
    managementApi.createCatalog(principalRoleName, catalog);

    restCatalog =
        IcebergHelper.restCatalog(endpoints, currentCatalogName, Map.of(), principalToken);
    restCatalog.createNamespace(NS1);
  }

  @AfterEach
  public void cleanUp() throws IOException {
    try {
      if (restCatalog != null) {
        restCatalog.close();
      }
      // PolarisClient.cleanUp() drops the namespaces, which fails while they hold Icechunk
      // repositories.
      catalogApi
          .listAllNamespacesChildFirst(currentCatalogName)
          .forEach(namespace -> icechunkRepositoryApi.purge(currentCatalogName, namespace));
    } finally {
      client.cleanUp(adminToken);
    }
  }

  @Test
  public void testCreateLoadListAndDropIcechunkRepository() {
    String location = repoLocation(REPO);
    // The repository root is stored with a trailing slash, and it is not one of the properties.
    IcechunkRepository expected =
        new IcechunkRepository(REPO.name(), location + "/", Map.of("owner", "alice"));

    LoadIcechunkRepositoryResponse created =
        icechunkRepositoryApi.createIcechunkRepository(
            currentCatalogName, REPO, location, Map.of("owner", "alice"));
    assertThat(created.getRepository()).isEqualTo(expected);
    assertThat(created.getStorageAccessConfigs()).isEmpty();

    LoadIcechunkRepositoryResponse loaded =
        icechunkRepositoryApi.loadIcechunkRepository(currentCatalogName, REPO);
    assertThat(loaded.getRepository()).isEqualTo(expected);
    assertThat(loaded.getStorageAccessConfigs()).isEmpty();
    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1))
        .containsExactly(REPO);

    assertThatThrownBy(() -> restCatalog.dropNamespace(NS1))
        .isInstanceOf(NamespaceNotEmptyException.class)
        .hasMessageContaining("Namespace ns1 is not empty");

    icechunkRepositoryApi.dropIcechunkRepository(currentCatalogName, REPO);

    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1)).isEmpty();
    assertErrorResponse(
        icechunkRepositoryApi.load(currentCatalogName, REPO, null, null),
        NOT_FOUND,
        "Icechunk repository does not exist: ns1.repo");
    assertThat(restCatalog.dropNamespace(NS1)).isTrue();
  }

  @Test
  public void testRepositoryResponseWrapperAndNoLegacyRoutes() throws IOException {
    var mapper = JsonMapper.builder().build();
    try (Response response = create(createRequest(REPO.name(), repoLocation(REPO), Map.of()))) {
      assertThat(response.getStatus()).isEqualTo(OK.getStatusCode());
      JsonNode json = mapper.readTree(response.readEntity(String.class));
      assertThat(json.has("repository")).isTrue();
      assertThat(json.has("table")).isFalse();
      assertThat(json.path("repository").path("name").asText()).isEqualTo(REPO.name());
      assertThat(json.path("repository").path("location").asText())
          .isEqualTo(repoLocation(REPO) + "/");
    }
    try (Response response = icechunkRepositoryApi.load(currentCatalogName, REPO, null, null)) {
      assertThat(response.getStatus()).isEqualTo(OK.getStatusCode());
      JsonNode json = mapper.readTree(response.readEntity(String.class));
      assertThat(json.has("repository")).isTrue();
      assertThat(json.has("table")).isFalse();
    }
    for (String suffix : List.of("", "/repo", "/repo/credentials")) {
      try (Response response =
          icechunkRepositoryApi
              .request(
                  "polaris/v1/{cat}/namespaces/ns1/icechunk-tables" + suffix,
                  Map.of("cat", currentCatalogName),
                  Map.of())
              .get()) {
        assertThat(response.getStatus()).isEqualTo(NOT_FOUND.getStatusCode());
      }
    }
  }

  @Test
  public void testPaginatedListIcechunkRepositories() {
    List<TableIdentifier> repositories =
        IntStream.range(0, 5).mapToObj(i -> TableIdentifier.of(NS1, "repo" + i)).toList();
    repositories.forEach(
        repository ->
            icechunkRepositoryApi.createIcechunkRepository(
                currentCatalogName, repository, repoLocation(repository), Map.of()));

    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1))
        .containsExactlyInAnyOrderElementsOf(repositories);
    for (var pageSize : List.of(1, 2, 3, 5, 10)) {
      List<TableIdentifier> listed = new ArrayList<>();
      String pageToken = null;
      do {
        ListIcechunkRepositoriesResponse response =
            icechunkRepositoryApi.listIcechunkRepositories(
                currentCatalogName, NS1, pageToken, String.valueOf(pageSize));
        assertThat(response.getIdentifiers()).hasSizeLessThanOrEqualTo(pageSize);
        listed.addAll(response.getIdentifiers());
        pageToken = response.getNextPageToken();
      } while (pageToken != null);
      assertThat(listed)
          .as("Paginated results for pageSize = " + pageSize)
          .containsExactlyInAnyOrderElementsOf(repositories);
    }
  }

  @Test
  public void testMissingIcechunkRepositoryOrNamespaceIsNotFound() {
    TableIdentifier missing = TableIdentifier.of(NS1, "missing");
    String noSuchRepository = "Icechunk repository does not exist: ns1.missing";
    assertErrorResponse(
        icechunkRepositoryApi.load(currentCatalogName, missing, null, null),
        NOT_FOUND,
        noSuchRepository);
    assertErrorResponse(
        icechunkRepositoryApi.load(currentCatalogName, missing, VENDED_CREDENTIALS, "read-write"),
        NOT_FOUND,
        noSuchRepository);
    assertErrorResponse(
        icechunkRepositoryApi.loadCredentials(currentCatalogName, missing, null),
        NOT_FOUND,
        noSuchRepository);
    assertErrorResponse(
        icechunkRepositoryApi.drop(currentCatalogName, missing), NOT_FOUND, noSuchRepository);

    Namespace missingNamespace = Namespace.of("missing");
    String noSuchNamespace = "Namespace does not exist: missing";
    assertErrorResponse(
        icechunkRepositoryApi.list(currentCatalogName, missingNamespace, null, null),
        NOT_FOUND,
        noSuchNamespace);
    assertErrorResponse(
        icechunkRepositoryApi.create(
            currentCatalogName,
            missingNamespace,
            createRequest("repo", catalogBaseLocation + "/missing/repo", Map.of()),
            null),
        NOT_FOUND,
        noSuchNamespace);
  }

  @Test
  public void testCreateIcechunkRepositoryWithTakenNameConflicts() {
    icechunkRepositoryApi.createIcechunkRepository(
        currentCatalogName, REPO, repoLocation(REPO), Map.of());
    restCatalog.createTable(ICEBERG_TABLE, SCHEMA);

    String otherLocation = catalogBaseLocation + "/ns1/other";
    assertErrorResponse(
        create(createRequest(REPO.name(), otherLocation, Map.of())),
        CONFLICT,
        "Icechunk repository already exists: ns1.repo");
    assertErrorResponse(
        create(createRequest(ICEBERG_TABLE.name(), otherLocation, Map.of())),
        CONFLICT,
        "Table already exists: ns1.tbl");
    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1))
        .containsExactly(REPO);
  }

  @Test
  public void testCreateIcechunkRepositoryRejectsForbiddenLocations() {
    icechunkRepositoryApi.createIcechunkRepository(
        currentCatalogName, REPO, repoLocation(REPO), Map.of());
    String icebergTableLocation = restCatalog.createTable(ICEBERG_TABLE, SCHEMA).location();

    // Outside the catalog's allowed locations.
    assertErrorResponse(
        create(createRequest("other", baseLocation + "/outside/other", Map.of())),
        FORBIDDEN,
        "Invalid locations");
    // Inside the allowed locations, but outside the namespace location.
    assertErrorResponse(
        create(createRequest("other", catalogBaseLocation + "/elsewhere/other", Map.of())),
        FORBIDDEN,
        "Invalid locations");
    // The namespace location itself, and the locations of the Icechunk repository and of the
    // Iceberg table, or locations inside them.
    for (String location :
        List.of(
            catalogBaseLocation + "/ns1",
            repoLocation(REPO),
            repoLocation(REPO) + "/other",
            icebergTableLocation,
            icebergTableLocation + "/other")) {
      assertErrorResponse(
          create(createRequest("other", location, Map.of())),
          FORBIDDEN,
          "conflicts with existing table or namespace");
    }
    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1))
        .containsExactly(REPO);

    // A sibling whose location only shares a string prefix with the repository does not overlap.
    TableIdentifier sibling = TableIdentifier.of(NS1, "repo_other");
    icechunkRepositoryApi.createIcechunkRepository(
        currentCatalogName, sibling, repoLocation(REPO) + "-other", Map.of());
    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1))
        .containsExactlyInAnyOrder(REPO, sibling);
  }

  @Test
  public void testInvalidIcechunkRepositoryRequestsAreRejected() {
    String location = repoLocation(REPO);
    assertErrorResponse(
        create(createRequest(REPO.name(), null, Map.of())),
        BAD_REQUEST,
        "location: must not be null");
    assertErrorResponse(
        create(
            createRequest(
                REPO.name(),
                location,
                Map.of(PolarisEntityConstants.ENTITY_BASE_LOCATION, location))),
        BAD_REQUEST,
        "must not contain 'location'");
    assertErrorResponse(
        create(createRequest(REPO.name(), location, Map.of("polaris.reserved", "true"))),
        BAD_REQUEST,
        "reserved prefix");
    assertErrorResponse(
        create(createRequest("bad/name", location, Map.of())), BAD_REQUEST, "Entity name");
    assertErrorResponse(
        icechunkRepositoryApi.create(
            currentCatalogName,
            NS1,
            createRequest(REPO.name(), location, Map.of()),
            "remote-signing"),
        BAD_REQUEST,
        "Unsupported access delegation mode 'remote-signing'");
    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1)).isEmpty();

    icechunkRepositoryApi.createIcechunkRepository(currentCatalogName, REPO, location, Map.of());
    assertErrorResponse(
        icechunkRepositoryApi.load(currentCatalogName, REPO, "remote-signing", null),
        BAD_REQUEST,
        "Unsupported access delegation mode 'remote-signing'");
    assertErrorResponse(
        icechunkRepositoryApi.load(currentCatalogName, REPO, VENDED_CREDENTIALS, "write"),
        BAD_REQUEST,
        "Unsupported access-mode 'write'");
    assertErrorResponse(
        icechunkRepositoryApi.loadCredentials(currentCatalogName, REPO, "write"),
        BAD_REQUEST,
        "Unsupported access-mode 'write'");
  }

  @Test
  public void testGrantsOnIcechunkRepository() {
    icechunkRepositoryApi.createIcechunkRepository(
        currentCatalogName, REPO, repoLocation(REPO), Map.of());
    managementApi.createCatalogRole(currentCatalogName, "catalogrole1");

    List<TableGrant> tableGrants =
        Arrays.stream(TablePrivilege.values())
            .map(PolarisIcechunkRepositoryIntegrationTest::repoGrant)
            .toList();
    tableGrants.forEach(g -> managementApi.addGrant(currentCatalogName, "catalogrole1", g));

    assertThat(managementApi.listGrants(currentCatalogName, "catalogrole1").getGrants())
        .containsExactlyInAnyOrderElementsOf(tableGrants);
  }

  @Test
  public void testTableGrantsControlAccessToIcechunkRepository() {
    icechunkRepositoryApi.createIcechunkRepository(
        currentCatalogName, REPO, repoLocation(REPO), Map.of());

    String readerRoleName = client.newEntityName("icechunk-reader-role");
    PrincipalWithCredentials reader =
        managementApi.createPrincipalWithRole(
            client.newEntityName("icechunk-reader"), readerRoleName);
    managementApi.createCatalogRole(currentCatalogName, "icechunk_reader");
    managementApi.addGrant(
        currentCatalogName, "icechunk_reader", repoGrant(TablePrivilege.TABLE_READ_DATA));
    managementApi.grantCatalogRoleToPrincipalRole(
        readerRoleName,
        currentCatalogName,
        managementApi.getCatalogRole(currentCatalogName, "icechunk_reader"));
    IcechunkRepositoryApi readerApi = client.icechunkRepositoryApi(client.obtainToken(reader));

    // TABLE_READ_DATA allows loading the repository and read access to its contents. FILE storage
    // vends no credentials, so no storage access configs are returned.
    assertThat(readerApi.loadIcechunkRepository(currentCatalogName, REPO).getRepository().getName())
        .isEqualTo(REPO.name());
    try (Response response = readerApi.load(currentCatalogName, REPO, VENDED_CREDENTIALS, "read")) {
      assertThat(response.getStatus()).isEqualTo(OK.getStatusCode());
    }
    assertThat(
            readerApi
                .loadIcechunkRepositoryCredentials(currentCatalogName, REPO, "read")
                .getStorageAccessConfigs())
        .isEmpty();

    // Write access requires TABLE_WRITE_DATA, and dropping the repository requires TABLE_DROP.
    String writeDenied = "is not authorized for op LOAD_TABLE_WITH_WRITE_DELEGATION";
    assertErrorResponse(
        readerApi.load(currentCatalogName, REPO, VENDED_CREDENTIALS, "read-write"),
        FORBIDDEN,
        writeDenied);
    // The removed header is not an alias: it requests no delegation, even with read-write mode.
    try (Response response =
        readerApi
            .request(
                "polaris/v1/{cat}/namespaces/ns1/icechunk-repositories/repo",
                Map.of("cat", currentCatalogName),
                Map.of("access-mode", "read-write"))
            .header("Polaris-Icechunk-Table-Access-Delegation", VENDED_CREDENTIALS)
            .get()) {
      assertThat(response.getStatus()).isEqualTo(OK.getStatusCode());
      assertThat(
              response.readEntity(LoadIcechunkRepositoryResponse.class).getStorageAccessConfigs())
          .isEmpty();
    }
    assertErrorResponse(
        readerApi.loadCredentials(currentCatalogName, REPO, "read-write"), FORBIDDEN, writeDenied);
    assertErrorResponse(
        readerApi.drop(currentCatalogName, REPO),
        FORBIDDEN,
        "is not authorized for op DROP_TABLE_WITHOUT_PURGE");

    managementApi.addGrant(
        currentCatalogName, "icechunk_reader", repoGrant(TablePrivilege.TABLE_WRITE_DATA));
    assertThat(
            readerApi
                .loadIcechunkRepositoryCredentials(currentCatalogName, REPO, "read-write")
                .getStorageAccessConfigs())
        .isEmpty();
  }

  @Test
  public void testIcechunkRepositoryEndpointsAreAdvertised() {
    try (Response response =
        catalogApi.request("v1/config", Map.of(), Map.of("warehouse", currentCatalogName)).get()) {
      assertThat(response.getStatus()).isEqualTo(OK.getStatusCode());
      assertThat(response.readEntity(ConfigResponse.class).endpoints())
          .containsAll(IcechunkRepositoryEndpoints.ICECHUNK_REPOSITORY_ENDPOINTS)
          .allSatisfy(
              endpoint -> assertThat(endpoint.toString()).doesNotContain("icechunk-tables"));
    }
  }

  @Test
  public void testIcebergApisDoNotOperateOnIcechunkRepositories() {
    icechunkRepositoryApi.createIcechunkRepository(
        currentCatalogName, REPO, repoLocation(REPO), Map.of());
    restCatalog.createTable(ICEBERG_TABLE, SCHEMA);

    assertThat(restCatalog.tableExists(REPO)).isFalse();
    assertThatThrownBy(() -> restCatalog.loadTable(REPO))
        .isInstanceOf(NoSuchTableException.class)
        .hasMessageContaining("Table does not exist: ns1.repo");
    assertThat(restCatalog.dropTable(REPO)).isFalse();
    assertThat(restCatalog.listTables(NS1)).containsExactly(ICEBERG_TABLE);
    assertThatThrownBy(() -> restCatalog.createTable(REPO, SCHEMA))
        .isInstanceOf(AlreadyExistsException.class)
        .hasMessageContaining("Icechunk repository with same name already exists: ns1.repo");
    assertThatThrownBy(
            () ->
                restCatalog
                    .buildView(REPO)
                    .withSchema(SCHEMA)
                    .withDefaultNamespace(NS1)
                    .withQuery("spark", "select * from ns1.tbl")
                    .create())
        .isInstanceOf(AlreadyExistsException.class)
        .hasMessageContaining("Icechunk repository with same name already exists: ns1.repo");
    assertThatThrownBy(() -> restCatalog.renameTable(ICEBERG_TABLE, REPO))
        .isInstanceOf(AlreadyExistsException.class)
        .hasMessageContaining(
            "Cannot rename ns1.tbl to ns1.repo. Icechunk repository already exists");

    // The Icechunk repository is unchanged, and the Icechunk API does not see the Iceberg table.
    assertThat(
            icechunkRepositoryApi
                .loadIcechunkRepository(currentCatalogName, REPO)
                .getRepository()
                .getLocation())
        .isEqualTo(repoLocation(REPO) + "/");
    assertThat(icechunkRepositoryApi.listIcechunkRepositories(currentCatalogName, NS1))
        .containsExactly(REPO);
    assertErrorResponse(
        icechunkRepositoryApi.load(currentCatalogName, ICEBERG_TABLE, null, null),
        NOT_FOUND,
        "Icechunk repository does not exist: ns1.tbl");
  }

  private Response create(CreateIcechunkRepositoryRequest request) {
    return icechunkRepositoryApi.create(currentCatalogName, NS1, request, null);
  }

  private String repoLocation(TableIdentifier identifier) {
    return catalogBaseLocation
        + "/"
        + String.join("/", identifier.namespace().levels())
        + "/"
        + identifier.name();
  }

  private static CreateIcechunkRepositoryRequest createRequest(
      String name, @Nullable String location, Map<String, String> properties) {
    return CreateIcechunkRepositoryRequest.builder()
        .setName(name)
        .setLocation(location)
        .setProperties(properties)
        .build();
  }

  private static TableGrant repoGrant(TablePrivilege privilege) {
    return new TableGrant(
        List.of(NS1.levels()), REPO.name(), privilege, GrantResource.TypeEnum.TABLE);
  }

  private static void assertErrorResponse(
      Response response, Response.Status status, String message) {
    try (response) {
      assertThat(response.getStatus()).isEqualTo(status.getStatusCode());
      assertThat(response.readEntity(ErrorResponse.class).message()).contains(message);
    }
  }

  private static String stripTrailingSlash(String uri) {
    return uri.endsWith("/") && uri.length() > "file:///".length()
        ? uri.substring(0, uri.length() - 1)
        : uri;
  }
}
