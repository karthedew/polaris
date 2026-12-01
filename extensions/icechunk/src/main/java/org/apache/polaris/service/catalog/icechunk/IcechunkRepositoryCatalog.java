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

import static java.util.Objects.requireNonNull;
import static org.apache.polaris.service.catalog.common.ExceptionUtils.noSuchNamespaceException;
import static org.apache.polaris.service.catalog.common.ExceptionUtils.notFoundExceptionForTableLikeEntity;

import java.util.List;
import java.util.Map;
import org.apache.iceberg.catalog.Namespace;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.BadRequestException;
import org.apache.iceberg.exceptions.ForbiddenException;
import org.apache.iceberg.exceptions.ServiceFailureException;
import org.apache.polaris.core.auth.PolarisPrincipal;
import org.apache.polaris.core.catalog.PolarisCatalogHelpers;
import org.apache.polaris.core.config.FeatureConfiguration;
import org.apache.polaris.core.context.CallContext;
import org.apache.polaris.core.entity.CatalogEntity;
import org.apache.polaris.core.entity.PolarisBaseEntity;
import org.apache.polaris.core.entity.PolarisEntity;
import org.apache.polaris.core.entity.PolarisEntitySubType;
import org.apache.polaris.core.entity.PolarisEntityType;
import org.apache.polaris.core.entity.table.GenericTableEntity;
import org.apache.polaris.core.persistence.PolarisMetaStoreManager;
import org.apache.polaris.core.persistence.PolarisResolvedPathWrapper;
import org.apache.polaris.core.persistence.dao.entity.DropEntityResult;
import org.apache.polaris.core.persistence.pagination.Page;
import org.apache.polaris.core.persistence.pagination.PageToken;
import org.apache.polaris.core.persistence.resolver.PolarisResolutionManifestCatalogView;
import org.apache.polaris.core.persistence.resolver.ResolutionManifestFactory;
import org.apache.polaris.core.persistence.resolver.ResolvedPathKey;
import org.apache.polaris.core.storage.StorageLocation;
import org.apache.polaris.service.catalog.generic.PolarisGenericTableCatalog;

/**
 * Creates, loads, lists and drops Icechunk repositories. A repository is stored as a Generic Table
 * of the format {@link #FORMAT}, whose base location is the repository root. Polaris stores the
 * identity and the root of an Icechunk repository; it never reads or writes the repository itself.
 */
public class IcechunkRepositoryCatalog {
  /** The Generic Table format that marks an Icechunk repository. */
  public static final String FORMAT = "icechunk";

  private final PolarisMetaStoreManager metaStoreManager;
  private final CallContext callContext;
  private final PolarisResolutionManifestCatalogView resolvedEntityView;
  private final CatalogEntity catalogEntity;
  private final PolarisGenericTableCatalog genericTableCatalog;

  public IcechunkRepositoryCatalog(
      PolarisMetaStoreManager metaStoreManager,
      CallContext callContext,
      PolarisResolutionManifestCatalogView resolvedEntityView,
      ResolutionManifestFactory resolutionManifestFactory,
      PolarisPrincipal principal) {
    this.metaStoreManager = metaStoreManager;
    this.callContext = callContext;
    this.resolvedEntityView = requireNonNull(resolvedEntityView, "No resolved entity view");
    this.catalogEntity =
        requireNonNull(resolvedEntityView.getResolvedCatalogEntity(), "No resolved catalog entity");
    this.genericTableCatalog =
        new PolarisGenericTableCatalog(
            metaStoreManager,
            callContext,
            resolvedEntityView,
            resolutionManifestFactory,
            principal);
  }

  /**
   * Creates the repository as a Generic Table, which validates the location against the catalog's
   * location rules and against overlaps with other tables and namespaces.
   */
  public GenericTableEntity createIcechunkRepository(
      TableIdentifier tableIdentifier, String location, Map<String, String> properties) {
    if (!callContext
        .getRealmConfig()
        .getConfig(FeatureConfiguration.ALLOW_CLIENT_SPECIFIED_TABLE_LOCATION, catalogEntity)) {
      throw new BadRequestException(
          "Catalog %s does not allow client-specified table locations (%s), "
              + "but an Icechunk repository requires one",
          catalogEntity.getName(),
          FeatureConfiguration.ALLOW_CLIENT_SPECIFIED_TABLE_LOCATION.key());
    }
    return genericTableCatalog.createGenericTable(
        tableIdentifier, FORMAT, StorageLocation.ensureTrailingSlash(location), null, properties);
  }

  public GenericTableEntity loadIcechunkRepository(TableIdentifier tableIdentifier) {
    return GenericTableEntity.of(resolveIcechunkRepository(tableIdentifier).getRawLeafEntity());
  }

  /** Removes the registration only. No cleanup task is scheduled for the repository. */
  public void dropIcechunkRepository(TableIdentifier tableIdentifier) {
    PolarisResolvedPathWrapper resolvedEntities = resolveIcechunkRepository(tableIdentifier);

    DropEntityResult dropEntityResult =
        metaStoreManager.dropEntityIfExists(
            callContext.getPolarisCallContext(),
            PolarisEntity.toCoreList(resolvedEntities.getRawParentPath()),
            resolvedEntities.getRawLeafEntity(),
            Map.of(),
            false);
    if (dropEntityResult.isSuccess()) {
      return;
    }
    switch (dropEntityResult.getReturnStatus()) {
      case ENTITY_NOT_FOUND, CATALOG_PATH_CANNOT_BE_RESOLVED ->
          throw notFoundExceptionForTableLikeEntity(
              tableIdentifier, PolarisEntitySubType.GENERIC_TABLE);
      case ENTITY_UNDROPPABLE ->
          throw new ForbiddenException(
              "Icechunk repository %s cannot be dropped: %s",
              tableIdentifier, dropEntityResult.getExtraInformation());
      default ->
          throw new ServiceFailureException(
              "Failed to drop Icechunk repository %s, status=%s, extraInfo=%s",
              tableIdentifier,
              dropEntityResult.getReturnStatus(),
              dropEntityResult.getExtraInformation());
    }
  }

  public Page<TableIdentifier> listIcechunkRepositories(Namespace namespace, PageToken pageToken) {
    PolarisResolvedPathWrapper resolvedEntities =
        resolvedEntityView.getResolvedPath(ResolvedPathKey.ofNamespace(namespace));
    if (resolvedEntities == null) {
      throw noSuchNamespaceException(namespace);
    }

    List<PolarisEntity> catalogPath = resolvedEntities.getRawFullPath();
    Namespace parentNamespace = PolarisCatalogHelpers.parentNamespace(catalogPath);
    // The format is not part of the entity's name record, so the full entities are filtered.
    return metaStoreManager
        .listFullEntities(
            callContext.getPolarisCallContext(),
            PolarisEntity.toCoreList(catalogPath),
            PolarisEntityType.TABLE_LIKE,
            PolarisEntitySubType.GENERIC_TABLE,
            IcechunkRepositoryCatalog::isIcechunkRepository,
            pageToken)
        .map(entity -> TableIdentifier.of(parentNamespace, entity.getName()));
  }

  /**
   * Returns the path resolved for authorization, so that a repository replaced since then is not
   * acted on. A Generic Table of another format is reported as not found, with the same message as
   * a missing table.
   */
  private PolarisResolvedPathWrapper resolveIcechunkRepository(TableIdentifier tableIdentifier) {
    PolarisResolvedPathWrapper resolvedEntities =
        resolvedEntityView.getResolvedPath(
            ResolvedPathKey.ofTableLike(tableIdentifier), PolarisEntitySubType.GENERIC_TABLE);
    if (resolvedEntities == null
        || resolvedEntities.getRawLeafEntity() == null
        || !isIcechunkRepository(resolvedEntities.getRawLeafEntity())) {
      throw notFoundExceptionForTableLikeEntity(
          tableIdentifier, PolarisEntitySubType.GENERIC_TABLE);
    }
    return resolvedEntities;
  }

  private static boolean isIcechunkRepository(PolarisBaseEntity entity) {
    return FORMAT.equals(entity.getInternalPropertiesAsMap().get(GenericTableEntity.FORMAT_KEY));
  }
}
