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

import com.google.common.annotations.VisibleForTesting;
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.polaris.core.collection.ImmutableAttributeMap;
import org.apache.polaris.core.context.RealmContext;
import org.apache.polaris.core.rest.NamespaceUtils;
import org.apache.polaris.service.catalog.CatalogPrefixParser;
import org.apache.polaris.service.catalog.api.PolarisCatalogIcechunkRepositoryApiService;
import org.apache.polaris.service.catalog.common.CatalogAdapter;
import org.apache.polaris.service.events.EventAttributes;
import org.apache.polaris.service.events.PolarisEvent;
import org.apache.polaris.service.events.PolarisEventDispatcher;
import org.apache.polaris.service.events.PolarisEventMetadataFactory;
import org.apache.polaris.service.events.PolarisEventType;
import org.apache.polaris.service.types.CreateIcechunkRepositoryRequest;

/**
 * Emits Icechunk repository events. Events carry only the catalog name and the identifier (or the
 * namespace, for list), never request or response objects: responses can carry storage credentials.
 */
@Decorator
@Priority(1000)
public class CatalogIcechunkRepositoryEventServiceDelegator
    implements PolarisCatalogIcechunkRepositoryApiService, CatalogAdapter {

  @Inject @Delegate IcechunkRepositoryCatalogAdapter delegate;
  @Inject PolarisEventDispatcher polarisEventDispatcher;
  @Inject PolarisEventMetadataFactory eventMetadataFactory;
  @Inject CatalogPrefixParser prefixParser;

  // Default constructor for CDI
  public CatalogIcechunkRepositoryEventServiceDelegator() {}

  @VisibleForTesting
  public CatalogIcechunkRepositoryEventServiceDelegator(
      IcechunkRepositoryCatalogAdapter delegate,
      PolarisEventDispatcher polarisEventDispatcher,
      PolarisEventMetadataFactory eventMetadataFactory,
      CatalogPrefixParser prefixParser) {
    this.delegate = delegate;
    this.polarisEventDispatcher = polarisEventDispatcher;
    this.eventMetadataFactory = eventMetadataFactory;
    this.prefixParser = prefixParser;
  }

  @Override
  public Response createIcechunkRepository(
      String prefix,
      String namespace,
      CreateIcechunkRepositoryRequest createIcechunkRepositoryRequest,
      String polarisIcechunkRepositoryAccessDelegation,
      RealmContext realmContext,
      SecurityContext securityContext) {
    String catalogName = prefixParser.prefixToCatalogName(prefix);
    TableIdentifier identifier =
        repositoryIdentifier(namespace, createIcechunkRepositoryRequest.getName());
    dispatchRepositoryEvent(
        PolarisEventType.BEFORE_CREATE_ICECHUNK_REPOSITORY, catalogName, identifier);
    Response resp =
        delegate.createIcechunkRepository(
            prefix,
            namespace,
            createIcechunkRepositoryRequest,
            polarisIcechunkRepositoryAccessDelegation,
            realmContext,
            securityContext);
    dispatchRepositoryEvent(
        PolarisEventType.AFTER_CREATE_ICECHUNK_REPOSITORY, catalogName, identifier);
    return resp;
  }

  @Override
  public Response dropIcechunkRepository(
      String prefix,
      String namespace,
      String icechunkRepository,
      RealmContext realmContext,
      SecurityContext securityContext) {
    String catalogName = prefixParser.prefixToCatalogName(prefix);
    TableIdentifier identifier = repositoryIdentifier(namespace, icechunkRepository);
    dispatchRepositoryEvent(
        PolarisEventType.BEFORE_DROP_ICECHUNK_REPOSITORY, catalogName, identifier);
    Response resp =
        delegate.dropIcechunkRepository(
            prefix, namespace, icechunkRepository, realmContext, securityContext);
    dispatchRepositoryEvent(
        PolarisEventType.AFTER_DROP_ICECHUNK_REPOSITORY, catalogName, identifier);
    return resp;
  }

  @Override
  public Response listIcechunkRepositories(
      String prefix,
      String namespace,
      String pageToken,
      Integer pageSize,
      RealmContext realmContext,
      SecurityContext securityContext) {
    String catalogName = prefixParser.prefixToCatalogName(prefix);
    Namespace namespaceObj =
        NamespaceUtils.splitNamespace(namespace, NamespaceUtils.DEFAULT_NAMESPACE_SEPARATOR);
    if (polarisEventDispatcher.hasListeners(PolarisEventType.BEFORE_LIST_ICECHUNK_REPOSITORIES)) {
      polarisEventDispatcher.dispatch(
          new PolarisEvent(
              PolarisEventType.BEFORE_LIST_ICECHUNK_REPOSITORIES,
              eventMetadataFactory.create(),
              ImmutableAttributeMap.builder()
                  .put(EventAttributes.CATALOG_NAME, catalogName)
                  .put(EventAttributes.NAMESPACE, namespaceObj)
                  .build()));
    }
    Response resp =
        delegate.listIcechunkRepositories(
            prefix, namespace, pageToken, pageSize, realmContext, securityContext);
    if (polarisEventDispatcher.hasListeners(PolarisEventType.AFTER_LIST_ICECHUNK_REPOSITORIES)) {
      polarisEventDispatcher.dispatch(
          new PolarisEvent(
              PolarisEventType.AFTER_LIST_ICECHUNK_REPOSITORIES,
              eventMetadataFactory.create(),
              ImmutableAttributeMap.builder()
                  .put(EventAttributes.CATALOG_NAME, catalogName)
                  .put(EventAttributes.NAMESPACE, namespaceObj)
                  .build()));
    }
    return resp;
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
    String catalogName = prefixParser.prefixToCatalogName(prefix);
    TableIdentifier identifier = repositoryIdentifier(namespace, icechunkRepository);
    dispatchRepositoryEvent(
        PolarisEventType.BEFORE_LOAD_ICECHUNK_REPOSITORY, catalogName, identifier);
    Response resp =
        delegate.loadIcechunkRepository(
            prefix,
            namespace,
            icechunkRepository,
            polarisIcechunkRepositoryAccessDelegation,
            accessMode,
            realmContext,
            securityContext);
    dispatchRepositoryEvent(
        PolarisEventType.AFTER_LOAD_ICECHUNK_REPOSITORY, catalogName, identifier);
    return resp;
  }

  @Override
  public Response loadIcechunkRepositoryCredentials(
      String prefix,
      String namespace,
      String icechunkRepository,
      String accessMode,
      RealmContext realmContext,
      SecurityContext securityContext) {
    String catalogName = prefixParser.prefixToCatalogName(prefix);
    TableIdentifier identifier = repositoryIdentifier(namespace, icechunkRepository);
    dispatchRepositoryEvent(
        PolarisEventType.BEFORE_LOAD_ICECHUNK_REPOSITORY_CREDENTIALS, catalogName, identifier);
    Response resp =
        delegate.loadIcechunkRepositoryCredentials(
            prefix, namespace, icechunkRepository, accessMode, realmContext, securityContext);
    dispatchRepositoryEvent(
        PolarisEventType.AFTER_LOAD_ICECHUNK_REPOSITORY_CREDENTIALS, catalogName, identifier);
    return resp;
  }

  private void dispatchRepositoryEvent(
      PolarisEventType type, String catalogName, TableIdentifier identifier) {
    if (polarisEventDispatcher.hasListeners(type)) {
      polarisEventDispatcher.dispatch(
          new PolarisEvent(
              type,
              eventMetadataFactory.create(),
              ImmutableAttributeMap.builder()
                  .put(EventAttributes.CATALOG_NAME, catalogName)
                  .put(EventAttributes.TABLE_IDENTIFIER, identifier)
                  .build()));
    }
  }

  private static TableIdentifier repositoryIdentifier(String namespace, String name) {
    return TableIdentifier.of(
        NamespaceUtils.splitNamespace(namespace, NamespaceUtils.DEFAULT_NAMESPACE_SEPARATOR), name);
  }
}
