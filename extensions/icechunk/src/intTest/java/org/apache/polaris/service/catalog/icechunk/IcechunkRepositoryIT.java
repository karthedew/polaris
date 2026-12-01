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

import static org.apache.polaris.service.it.env.PolarisClient.polarisClient;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.jakarta.rs.json.JacksonJsonProvider;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.Response;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.polaris.core.admin.model.Catalog;
import org.apache.polaris.core.admin.model.CatalogGrant;
import org.apache.polaris.core.admin.model.CatalogPrivilege;
import org.apache.polaris.core.admin.model.CatalogProperties;
import org.apache.polaris.core.admin.model.CatalogRole;
import org.apache.polaris.core.admin.model.FileStorageConfigInfo;
import org.apache.polaris.core.admin.model.GrantResource;
import org.apache.polaris.core.admin.model.PolarisCatalog;
import org.apache.polaris.core.admin.model.PrincipalWithCredentials;
import org.apache.polaris.core.admin.model.StorageConfigInfo;
import org.apache.polaris.service.it.env.ClientCredentials;
import org.apache.polaris.service.it.env.PolarisApiEndpoints;
import org.apache.polaris.service.it.env.PolarisClient;
import org.apache.polaris.service.it.ext.PolarisIntegrationTestExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Integration tests for the Icechunk repository endpoints under {@code
 * /api/catalog/polaris/v1/{prefix}/namespaces/{namespace}/icechunk-repositories}.
 *
 * <p>Runs against a full Polaris server that has the {@code polaris-extensions-icechunk} module
 * assembled in. The server is spawned by the {@code polaris-server-test-runner} plugin and resolved
 * through {@code ExternalPolarisServerManager} (registered via {@code META-INF/services} in this
 * source set). The catalog uses file storage, for which no credentials are vended; credential
 * vending itself is covered by the unit tests.
 */
@ExtendWith(PolarisIntegrationTestExtension.class)
public class IcechunkRepositoryIT {

  private static final String DELEGATION_HEADER = "Polaris-Icechunk-Repository-Access-Delegation";
  private static final String REPOSITORIES =
      "polaris/v1/{cat}/namespaces/{ns}/icechunk-repositories";
  private static final String NS = "ns";

  private static PolarisApiEndpoints endpoints;
  private static PolarisClient client;
  private static Client restClient;
  private static String adminToken;

  @TempDir static Path tempDir;

  private String catalogName;
  private String catalogLocation;

  @BeforeAll
  public static void setup(PolarisApiEndpoints apiEndpoints, ClientCredentials credentials) {
    endpoints = apiEndpoints;
    client = polarisClient(endpoints);
    adminToken = client.obtainToken(credentials);
    restClient =
        ClientBuilder.newBuilder()
            .register(new JacksonJsonProvider(PolarisClient.buildObjectMapper()))
            .build();
  }

  @AfterAll
  public static void close() throws Exception {
    restClient.close();
    client.close();
  }

  @BeforeEach
  public void createCatalog() {
    catalogName = client.newEntityName("icechunk_it");
    catalogLocation = tempDir.resolve(catalogName).toUri().toString().replaceAll("/+$", "");
    Catalog catalog =
        PolarisCatalog.builder()
            .setType(Catalog.TypeEnum.INTERNAL)
            .setName(catalogName)
            .setProperties(new CatalogProperties(catalogLocation))
            .setStorageConfigInfo(
                FileStorageConfigInfo.builder(StorageConfigInfo.StorageTypeEnum.FILE)
                    .setAllowedLocations(List.of(catalogLocation))
                    .build())
            .build();
    client.managementApi(adminToken).createCatalog("service_admin", catalog);
    client.catalogApi(adminToken).createNamespace(catalogName, NS);
  }

  @AfterEach
  public void cleanUp() {
    // Repositories are Generic Tables, which the general clean-up does not drop.
    client.genericTableApi(adminToken).purge(catalogName, Namespace.of(NS));
    client.cleanUp(adminToken);
  }

  @Test
  public void repositoryLifecycle() {
    String location = catalogLocation + "/ns/repo";

    try (Response response = create(adminToken, "repo", location, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      JsonNode repository = response.readEntity(JsonNode.class).get("repository");
      assertThat(repository.get("name").asText()).isEqualTo("repo");
      assertThat(repository.get("location").asText()).isEqualTo(location + "/");
    }
    try (Response response = create(adminToken, "repo", location, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.CONFLICT.getStatusCode());
    }

    try (Response response = load(adminToken, "repo", null, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      JsonNode body = response.readEntity(JsonNode.class);
      assertThat(body.get("repository").get("location").asText()).isEqualTo(location + "/");
      assertThat(body.path("storage-access-configs")).isEmpty();
    }
    assertThat(listRepositories()).containsExactly("repo");

    // The repository is a Generic Table of the icechunk format.
    assertThat(
            client
                .genericTableApi(adminToken)
                .getGenericTable(catalogName, TableIdentifier.of(Namespace.of(NS), "repo"))
                .getFormat())
        .isEqualTo("icechunk");

    try (Response response = repository(adminToken, "repo").delete()) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.NO_CONTENT.getStatusCode());
    }
    try (Response response = load(adminToken, "repo", null, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.NOT_FOUND.getStatusCode());
    }
    assertThat(listRepositories()).isEmpty();
  }

  @Test
  public void genericTableOfAnotherFormatIsNotARepository() {
    client
        .genericTableApi(adminToken)
        .createGenericTable(
            catalogName, TableIdentifier.of(Namespace.of(NS), "other"), "delta", Map.of());
    try (Response response = create(adminToken, "repo", catalogLocation + "/ns/repo", null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }

    assertThat(listRepositories()).containsExactly("repo");
    try (Response response = load(adminToken, "other", null, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.NOT_FOUND.getStatusCode());
    }
    try (Response response = repository(adminToken, "other").delete()) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.NOT_FOUND.getStatusCode());
    }
    assertThat(client.genericTableApi(adminToken).listGenericTables(catalogName, Namespace.of(NS)))
        .extracting(TableIdentifier::name)
        .containsExactlyInAnyOrder("other", "repo");
  }

  @Test
  public void overlappingLocationIsRejected() {
    try (Response response = create(adminToken, "repo", catalogLocation + "/ns/repo", null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    try (Response response =
        create(adminToken, "nested", catalogLocation + "/ns/repo/nested", null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.FORBIDDEN.getStatusCode());
    }
  }

  @Test
  public void unauthenticatedRequestIsRejected() {
    try (Response response = repositories(null).get()) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.UNAUTHORIZED.getStatusCode());
    }
    try (Response response = create(null, "repo", catalogLocation + "/ns/repo", null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.UNAUTHORIZED.getStatusCode());
    }
  }

  @Test
  public void configAdvertisesTheEndpoints() {
    try (Response response =
        request(
                adminToken,
                restClient
                    .target(endpoints.catalogApiEndpoint())
                    .path("v1/config")
                    .queryParam("warehouse", catalogName))
            .get()) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      List<String> advertised = new ArrayList<>();
      response
          .readEntity(JsonNode.class)
          .path("endpoints")
          .forEach(endpoint -> advertised.add(endpoint.asText()));
      assertThat(advertised)
          .filteredOn(endpoint -> endpoint.contains("icechunk-repositories"))
          .hasSize(5);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"write", "READ", "read,read-write"})
  public void unknownAccessModeIsRejected(String accessMode) {
    try (Response response = create(adminToken, "repo", catalogLocation + "/ns/repo", null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    try (Response response = load(adminToken, "repo", "vended-credentials", accessMode)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.BAD_REQUEST.getStatusCode());
    }
    try (Response response = credentials(adminToken, "repo", accessMode)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.BAD_REQUEST.getStatusCode());
    }
  }

  /** Reading the registration does not allow obtaining storage credentials. */
  @Test
  public void metadataReaderCannotObtainCredentials() {
    try (Response response = create(adminToken, "repo", catalogLocation + "/ns/repo", null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    String principalRole = client.newEntityName("icechunk_it_reader_role");
    PrincipalWithCredentials reader =
        client
            .managementApi(adminToken)
            .createPrincipalWithRole(client.newEntityName("icechunk_it_reader"), principalRole);
    client.managementApi(adminToken).createCatalogRole(catalogName, "metadata-reader");
    client
        .managementApi(adminToken)
        .addGrant(
            catalogName,
            "metadata-reader",
            new CatalogGrant(
                CatalogPrivilege.TABLE_READ_PROPERTIES, GrantResource.TypeEnum.CATALOG));
    client
        .managementApi(adminToken)
        .grantCatalogRoleToPrincipalRole(
            principalRole, catalogName, new CatalogRole("metadata-reader"));
    String readerToken = client.obtainToken(reader);

    try (Response response = load(readerToken, "repo", null, null)) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }
    try (Response response = load(readerToken, "repo", "vended-credentials", "read")) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.FORBIDDEN.getStatusCode());
    }
    try (Response response = credentials(readerToken, "repo", "read")) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.FORBIDDEN.getStatusCode());
    }
    try (Response response = repository(readerToken, "repo").delete()) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.FORBIDDEN.getStatusCode());
    }
  }

  private List<String> listRepositories() {
    try (Response response = repositories(adminToken).get()) {
      assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
      List<String> names = new ArrayList<>();
      response
          .readEntity(JsonNode.class)
          .path("identifiers")
          .forEach(identifier -> names.add(identifier.get("name").asText()));
      return names;
    }
  }

  private Response create(String token, String name, String location, String delegation) {
    Invocation.Builder request = repositories(token);
    if (delegation != null) {
      request.header(DELEGATION_HEADER, delegation);
    }
    return request.post(Entity.json(Map.of("name", name, "location", location)));
  }

  private Response load(String token, String name, String delegation, String accessMode) {
    WebTarget target = repositoryTarget(name);
    if (accessMode != null) {
      target = target.queryParam("access-mode", accessMode);
    }
    Invocation.Builder request = request(token, target);
    if (delegation != null) {
      request.header(DELEGATION_HEADER, delegation);
    }
    return request.get();
  }

  private Response credentials(String token, String name, String accessMode) {
    return request(
            token, repositoryTarget(name).path("credentials").queryParam("access-mode", accessMode))
        .get();
  }

  private Invocation.Builder repositories(String token) {
    return request(token, repositoriesTarget());
  }

  private Invocation.Builder repository(String token, String name) {
    return request(token, repositoryTarget(name));
  }

  private WebTarget repositoriesTarget() {
    return restClient
        .target(endpoints.catalogApiEndpoint())
        .path(REPOSITORIES)
        .resolveTemplate("cat", catalogName)
        .resolveTemplate("ns", NS);
  }

  private WebTarget repositoryTarget(String name) {
    return repositoriesTarget().path(name);
  }

  private static Invocation.Builder request(String token, WebTarget target) {
    Invocation.Builder request = target.request("application/json");
    endpoints.extraHeaders().forEach(request::header);
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return request;
  }
}
