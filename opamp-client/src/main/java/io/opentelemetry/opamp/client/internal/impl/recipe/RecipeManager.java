/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.opamp.client.internal.impl.recipe;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.opentelemetry.opamp.client.internal.request.Field;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * This class is internal and is hence not for public use. Its APIs are unstable and can change at
 * any time.
 */
public final class RecipeManager {
  private final Object recipeLock = new Object();
  private final List<Field> constantFields;
  @Nullable private RequestRecipe previousRecipe = null;
  @Nullable private RecipeBuilder builder;

  /** Fields of the recipes built since the last confirmed delivery. */
  private final Set<Field> unconfirmedFields = new HashSet<>();

  public static RecipeManager create(List<Field> constantFields) {
    return new RecipeManager(Collections.unmodifiableList(constantFields));
  }

  private RecipeManager(List<Field> constantFields) {
    this.constantFields = constantFields;
  }

  @Nullable
  public RequestRecipe previous() {
    synchronized (recipeLock) {
      return previousRecipe;
    }
  }

  /**
   * Marks the fields of all the recipes built so far as received by the server.
   *
   * <p>A WebSocket response does not say which request it answers, so a response is taken as a
   * confirmation of everything sent before it.
   */
  public void confirmDelivery() {
    synchronized (recipeLock) {
      unconfirmedFields.clear();
    }
  }

  /**
   * Adds to the next recipe the fields of all the recipes built since the last confirmed delivery.
   * More than one request can be on its way when a WebSocket connection fails.
   */
  public void restoreUnconfirmedFields() {
    synchronized (recipeLock) {
      next().fields.addAll(unconfirmedFields);
    }
  }

  @Nonnull
  public RecipeBuilder next() {
    synchronized (recipeLock) {
      if (builder == null) {
        builder = new RecipeBuilder(constantFields);
      }
      return builder;
    }
  }

  /**
   * Builder for {@link RequestRecipe}.
   *
   * <p>A thread can hold a builder while another one builds it. Fields added after that go to the
   * next recipe, so they are not lost.
   */
  public final class RecipeBuilder {
    private final Set<Field> fields = new HashSet<>();

    @CanIgnoreReturnValue
    public RecipeBuilder addField(Field field) {
      return addAllFields(Collections.singleton(field));
    }

    @CanIgnoreReturnValue
    public RecipeBuilder addAllFields(Collection<Field> fields) {
      synchronized (recipeLock) {
        next().fields.addAll(fields);
      }
      return this;
    }

    @CanIgnoreReturnValue
    public RecipeBuilder merge(RequestRecipe recipe) {
      return addAllFields(recipe.getFields());
    }

    public RequestRecipe build() {
      synchronized (recipeLock) {
        RequestRecipe recipe =
            new RequestRecipe(Collections.unmodifiableSet(new HashSet<>(next().fields)));
        previousRecipe = recipe;
        unconfirmedFields.addAll(recipe.getFields());
        builder = null;
        return recipe;
      }
    }

    private RecipeBuilder(List<Field> initialFields) {
      fields.addAll(initialFields);
    }
  }
}
