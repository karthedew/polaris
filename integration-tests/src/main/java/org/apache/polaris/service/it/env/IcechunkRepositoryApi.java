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
package org.apache.polaris.service.it.env;

import static jakarta.ws.rs.core.Response.Status.NO_CONTENT;
import static jakarta.ws.rs.core.Response.Status.OK;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.polaris.core.rest.NamespaceUtils;
import org.apache.polaris.service.types.CreateIcechunkRepositoryRequest;
import org.apache.polaris.service.types.ListIcechunkRepositoriesResponse;
import org.apache.polaris.service.types.LoadIcechunkRepositoryCredentialsResponse;
import org.apache.polaris.service.types.LoadIcechunkRepositoryResponse;
import org.jspecify.annotations.Nullable;

/**
 * A simple, non-exhaustive set of helper methods for accessing the Icechunk repositories REST API.
 *
 * <p>The {@code ...IcechunkRepository...} methods expect the request to succeed. The {@link
 * #create}, {@link #load}, {@link #loadCredentials}, {@link #drop} and {@link #list} methods return
 * the raw response, which the caller is responsible for checking and closing.
 *
 * @see PolarisClient#icechunkRepositoryApi(String)
 */
public class IcechunkRepositoryApi extends PolarisRestApi {
  private static final String ACCESS_DELEGATION_HEADER =
      "Polaris-Icechunk-Repository-Access-Delegation";
  private static final String REPOSITORIES_PATH =
      "polaris/v1/{cat}/namespaces/{ns}/icechunk-repositories";
  private static final String REPOSITORY_PATH = REPOSITORIES_PATH + "/{icechunk-repository}";

  IcechunkRepositoryApi(Client client, PolarisApiEndpoints endpoints, String authToken, URI uri) {
    super(client, endpoints, authToken, uri);
  }

  public void purge(String catalog, Namespace ns) {
    listIcechunkRepositories(catalog, ns).forEach(r -> dropIcechunkRepository(catalog, r));
  }

  public List<TableIdentifier> listIcechunkRepositories(String catalog, Namespace namespace) {
    List<TableIdentifier> identifiers = new ArrayList<>();
    String nextPageToken = null;
    do {
      ListIcechunkRepositoriesResponse response =
          listIcechunkRepositories(catalog, namespace, nextPageToken, null);
      identifiers.addAll(response.getIdentifiers());
      nextPageToken = response.getNextPageToken();
    } while (nextPageToken != null);
    return identifiers;
  }

  public ListIcechunkRepositoriesResponse listIcechunkRepositories(
      String catalog, Namespace namespace, @Nullable String pageToken, @Nullable String pageSize) {
    try (Response res = list(catalog, namespace, pageToken, pageSize)) {
      assertThat(res.getStatus()).isEqualTo(OK.getStatusCode());
      return res.readEntity(ListIcechunkRepositoriesResponse.class);
    }
  }

  public LoadIcechunkRepositoryResponse createIcechunkRepository(
      String catalog, TableIdentifier id, String location, Map<String, String> properties) {
    CreateIcechunkRepositoryRequest request =
        CreateIcechunkRepositoryRequest.builder()
            .setName(id.name())
            .setLocation(location)
            .setProperties(properties)
            .build();
    try (Response res = create(catalog, id.namespace(), request, null)) {
      assertThat(res.getStatus()).isEqualTo(OK.getStatusCode());
      return res.readEntity(LoadIcechunkRepositoryResponse.class);
    }
  }

  public LoadIcechunkRepositoryResponse loadIcechunkRepository(String catalog, TableIdentifier id) {
    try (Response res = load(catalog, id, null, null)) {
      assertThat(res.getStatus()).isEqualTo(OK.getStatusCode());
      return res.readEntity(LoadIcechunkRepositoryResponse.class);
    }
  }

  public LoadIcechunkRepositoryCredentialsResponse loadIcechunkRepositoryCredentials(
      String catalog, TableIdentifier id, @Nullable String accessMode) {
    try (Response res = loadCredentials(catalog, id, accessMode)) {
      assertThat(res.getStatus()).isEqualTo(OK.getStatusCode());
      return res.readEntity(LoadIcechunkRepositoryCredentialsResponse.class);
    }
  }

  public void dropIcechunkRepository(String catalog, TableIdentifier id) {
    try (Response res = drop(catalog, id)) {
      assertThat(res.getStatus()).isEqualTo(NO_CONTENT.getStatusCode());
    }
  }

  public Response list(
      String catalog, Namespace namespace, @Nullable String pageToken, @Nullable String pageSize) {
    Map<String, String> queryParams = new HashMap<>();
    if (pageToken != null) {
      queryParams.put("pageToken", pageToken);
    }
    if (pageSize != null) {
      queryParams.put("pageSize", pageSize);
    }
    return request(
            REPOSITORIES_PATH, Map.of("cat", catalog, "ns", joinNamespace(namespace)), queryParams)
        .get();
  }

  /**
   * Sends a create request. A non-null {@code accessDelegation} is sent as the access delegation
   * header.
   */
  public Response create(
      String catalog,
      Namespace namespace,
      CreateIcechunkRepositoryRequest createRequest,
      @Nullable String accessDelegation) {
    return withAccessDelegation(
            request(REPOSITORIES_PATH, Map.of("cat", catalog, "ns", joinNamespace(namespace))),
            accessDelegation)
        .post(Entity.json(createRequest));
  }

  /**
   * Sends a load request. A non-null {@code accessDelegation} is sent as the access delegation
   * header, and a non-null {@code accessMode} as the {@code access-mode} query parameter.
   */
  public Response load(
      String catalog,
      TableIdentifier id,
      @Nullable String accessDelegation,
      @Nullable String accessMode) {
    return withAccessDelegation(
            request(
                REPOSITORY_PATH,
                repositoryPathValues(catalog, id),
                accessModeParameter(accessMode)),
            accessDelegation)
        .get();
  }

  /** Sends a credentials request, with a non-null {@code accessMode} as the query parameter. */
  public Response loadCredentials(String catalog, TableIdentifier id, @Nullable String accessMode) {
    return request(
            REPOSITORY_PATH + "/credentials",
            repositoryPathValues(catalog, id),
            accessModeParameter(accessMode))
        .get();
  }

  public Response drop(String catalog, TableIdentifier id) {
    return request(REPOSITORY_PATH, repositoryPathValues(catalog, id)).delete();
  }

  private static Invocation.Builder withAccessDelegation(
      Invocation.Builder request, @Nullable String accessDelegation) {
    return accessDelegation == null
        ? request
        : request.header(ACCESS_DELEGATION_HEADER, accessDelegation);
  }

  private static Map<String, String> accessModeParameter(@Nullable String accessMode) {
    return accessMode == null ? Map.of() : Map.of("access-mode", accessMode);
  }

  private static Map<String, String> repositoryPathValues(String catalog, TableIdentifier id) {
    return Map.of(
        "cat", catalog, "ns", joinNamespace(id.namespace()), "icechunk-repository", id.name());
  }

  private static String joinNamespace(Namespace namespace) {
    return NamespaceUtils.joinNamespace(namespace, NamespaceUtils.DEFAULT_NAMESPACE_SEPARATOR);
  }
}
