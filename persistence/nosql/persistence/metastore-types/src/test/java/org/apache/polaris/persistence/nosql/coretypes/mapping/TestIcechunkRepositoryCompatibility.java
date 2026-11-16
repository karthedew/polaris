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
package org.apache.polaris.persistence.nosql.coretypes.mapping;

import static org.apache.polaris.persistence.nosql.api.obj.ObjSerializationHelper.contextualReader;
import static org.apache.polaris.persistence.nosql.api.obj.ObjTypes.objTypeById;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.apache.polaris.core.entity.table.IcechunkRepositoryEntity;
import org.apache.polaris.persistence.nosql.coretypes.ObjBase;
import org.apache.polaris.persistence.nosql.coretypes.content.IcechunkRepositoryObj;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TestIcechunkRepositoryCompatibility {
  @Test
  void readsStoredDiscriminatorAndPreservesIdentityAndLocation() {
    var mapper = JsonMapper.builder().findAndAddModules().build();
    // The database stores the type tag and immutable object ID separately from this payload.
    var storedType = objTypeById("ic-t");
    String storedPayload =
        """
        {
          "name": "forecast",
          "stableId": 13,
          "parentStableId": 12,
          "entityVersion": 4,
          "createTimestamp": "2020-09-13T12:26:40Z",
          "updateTimestamp": "2020-09-13T12:26:41Z",
          "properties": {"location": "s3://bucket/icechunk/weather", "owner": "alice"},
          "internalProperties": {"parent-namespace": "weather"}
        }
        """;
    assertThat(storedType.targetClass()).isEqualTo(IcechunkRepositoryObj.class);
    ObjBase stored =
        contextualReader(mapper, storedType, 41L, 1, null, 0L).readValue(storedPayload);
    assertThat(stored).isInstanceOf(IcechunkRepositoryObj.class);
    assertThat(stored.id()).isEqualTo(41L);

    var entity = EntityObjMappings.mapToEntity(stored, 11L);
    assertThat(entity.getTypeCode()).isEqualTo(7);
    assertThat(entity.getSubTypeCode()).isEqualTo(5);
    assertThat(entity.getId()).isEqualTo(13L);
    assertThat(entity.getParentId()).isEqualTo(12L);
    assertThat(entity.getCatalogId()).isEqualTo(11L);
    assertThat(IcechunkRepositoryEntity.of(entity).getBaseLocation())
        .isEqualTo("s3://bucket/icechunk/weather");
    ObjBase rewritten = EntityObjMappings.mapToObj(entity, Optional.empty()).id(41L).build();
    assertThat(rewritten).isEqualTo(stored);
    assertThat(mapper.writeValueAsString(rewritten.type())).isEqualTo("\"ic-t\"");
  }
}
