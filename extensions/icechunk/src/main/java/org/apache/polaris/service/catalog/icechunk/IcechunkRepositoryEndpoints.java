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

import com.google.common.base.Joiner;
import com.google.common.collect.ImmutableSet;
import java.util.Set;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.rest.Endpoint;
import org.apache.iceberg.rest.RESTUtil;

/** The Icechunk repository endpoints and their paths, relative to the catalog API base URI. */
public final class IcechunkRepositoryEndpoints {
  private IcechunkRepositoryEndpoints() {}

  public static final String V1_ICECHUNK_REPOSITORIES =
      "polaris/v1/{prefix}/namespaces/{namespace}/icechunk-repositories";
  public static final String V1_ICECHUNK_REPOSITORY =
      "polaris/v1/{prefix}/namespaces/{namespace}/icechunk-repositories/{icechunk-repository}";
  public static final String V1_ICECHUNK_REPOSITORY_CREDENTIALS =
      "polaris/v1/{prefix}/namespaces/{namespace}/icechunk-repositories/{icechunk-repository}/credentials";

  public static final Endpoint V1_LIST_ICECHUNK_REPOSITORIES =
      Endpoint.create("GET", V1_ICECHUNK_REPOSITORIES);
  public static final Endpoint V1_CREATE_ICECHUNK_REPOSITORY =
      Endpoint.create("POST", V1_ICECHUNK_REPOSITORIES);
  public static final Endpoint V1_LOAD_ICECHUNK_REPOSITORY =
      Endpoint.create("GET", V1_ICECHUNK_REPOSITORY);
  public static final Endpoint V1_DELETE_ICECHUNK_REPOSITORY =
      Endpoint.create("DELETE", V1_ICECHUNK_REPOSITORY);
  public static final Endpoint V1_LOAD_ICECHUNK_REPOSITORY_CREDENTIALS =
      Endpoint.create("GET", V1_ICECHUNK_REPOSITORY_CREDENTIALS);

  public static final Set<Endpoint> ICECHUNK_REPOSITORY_ENDPOINTS =
      ImmutableSet.<Endpoint>builder()
          .add(V1_LIST_ICECHUNK_REPOSITORIES)
          .add(V1_CREATE_ICECHUNK_REPOSITORY)
          .add(V1_DELETE_ICECHUNK_REPOSITORY)
          .add(V1_LOAD_ICECHUNK_REPOSITORY)
          .add(V1_LOAD_ICECHUNK_REPOSITORY_CREDENTIALS)
          .build();

  /** The path of the credentials endpoint of a repository. */
  public static String credentialsPath(
      String prefix, TableIdentifier identifier, String namespaceSeparatorEncoded) {
    return Joiner.on("/")
        .join(
            "polaris",
            "v1",
            prefix,
            "namespaces",
            RESTUtil.encodeNamespaceAsPathSegment(
                identifier.namespace(), namespaceSeparatorEncoded),
            "icechunk-repositories",
            RESTUtil.encodePathSegment(identifier.name()),
            "credentials");
  }
}
