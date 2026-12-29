/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.opamp.client.internal.impl.recipe;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.opamp.client.internal.request.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import javax.annotation.Nonnull;
import org.junit.jupiter.api.Test;

class RecipeManagerTest {

  @Test
  void verifyConstantValues() {
    RecipeManager recipeManager =
        RecipeManager.create(getFieldsAsList(Field.AGENT_DESCRIPTION, Field.FLAGS));

    // First run
    assertThat(recipeManager.next().build().getFields())
        .containsExactlyInAnyOrder(Field.AGENT_DESCRIPTION, Field.FLAGS);

    // Adding extra fields
    recipeManager.next().addField(Field.CAPABILITIES);

    assertThat(recipeManager.next().build().getFields())
        .containsExactlyInAnyOrder(Field.AGENT_DESCRIPTION, Field.FLAGS, Field.CAPABILITIES);

    // Not adding fields for the next build
    assertThat(recipeManager.next().build().getFields())
        .containsExactlyInAnyOrder(Field.AGENT_DESCRIPTION, Field.FLAGS);
  }

  @Test
  void verifyPreviousFields() {
    RecipeManager recipeManager =
        RecipeManager.create(getFieldsAsList(Field.CAPABILITIES, Field.FLAGS));

    // Previous build when there's none
    assertThat(recipeManager.previous()).isNull();

    // First build
    Collection<Field> fields =
        recipeManager.next().addField(Field.REMOTE_CONFIG_STATUS).build().getFields();
    assertThat(fields)
        .containsExactlyInAnyOrder(Field.CAPABILITIES, Field.FLAGS, Field.REMOTE_CONFIG_STATUS);
    assertThat(recipeManager.previous().getFields()).isEqualTo(fields);

    // Merging fields
    recipeManager.next().addField(Field.AGENT_DISCONNECT).merge(recipeManager.previous());
    assertThat(recipeManager.next().build().getFields())
        .containsExactlyInAnyOrder(
            Field.CAPABILITIES, Field.FLAGS, Field.REMOTE_CONFIG_STATUS, Field.AGENT_DISCONNECT);
  }

  @Test
  void fieldsAddedAfterBuildGoToNextRecipe() {
    RecipeManager recipeManager = RecipeManager.create(Collections.emptyList());
    RecipeManager.RecipeBuilder builder = recipeManager.next().addField(Field.HEALTH);
    RequestRecipe recipe = builder.build();

    // Another thread may still hold the builder.
    builder.addField(Field.AGENT_DESCRIPTION);

    assertThat(recipe.getFields()).containsExactly(Field.HEALTH);
    assertThat(recipeManager.next().build().getFields()).containsExactly(Field.AGENT_DESCRIPTION);
  }

  @Test
  void restoreFieldsOfAllRecipesBuiltSinceLastConfirmedDelivery() {
    RecipeManager recipeManager = RecipeManager.create(Collections.emptyList());
    recipeManager.next().addField(Field.HEALTH).build();
    recipeManager.confirmDelivery();
    recipeManager.next().addField(Field.AGENT_DESCRIPTION).build();
    recipeManager.next().addField(Field.EFFECTIVE_CONFIG).build();

    recipeManager.restoreUnconfirmedFields();

    assertThat(recipeManager.next().build().getFields())
        .containsExactlyInAnyOrder(Field.AGENT_DESCRIPTION, Field.EFFECTIVE_CONFIG);
  }

  @Nonnull
  private static List<Field> getFieldsAsList(Field... fields) {
    return new ArrayList<>(Arrays.asList(fields));
  }
}
