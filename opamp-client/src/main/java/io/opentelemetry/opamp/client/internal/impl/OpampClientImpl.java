/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.opamp.client.internal.impl;

import io.opentelemetry.opamp.client.OpampClient;
import io.opentelemetry.opamp.client.internal.impl.recipe.AgentToServerAppenders;
import io.opentelemetry.opamp.client.internal.impl.recipe.RecipeManager;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.AgentDescriptionAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.AgentDisconnectAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.CapabilitiesAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.CustomCapabilitiesAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.EffectiveConfigAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.FlagsAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.HealthAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.InstanceUidAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.RemoteConfigStatusAppender;
import io.opentelemetry.opamp.client.internal.impl.recipe.appenders.SequenceNumberAppender;
import io.opentelemetry.opamp.client.internal.request.Field;
import io.opentelemetry.opamp.client.internal.request.Request;
import io.opentelemetry.opamp.client.internal.response.MessageData;
import io.opentelemetry.opamp.client.internal.response.OpampServerResponseException;
import io.opentelemetry.opamp.client.internal.response.Response;
import io.opentelemetry.opamp.client.internal.state.ObservableState;
import io.opentelemetry.opamp.client.internal.state.State;
import io.opentelemetry.opamp.client.request.service.RequestService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import javax.annotation.Nonnull;
import okio.ByteString;
import opamp.proto.AgentCapabilities;
import opamp.proto.AgentDescription;
import opamp.proto.AgentToServer;
import opamp.proto.ComponentHealth;
import opamp.proto.RemoteConfigStatus;
import opamp.proto.ServerErrorResponse;
import opamp.proto.ServerToAgent;
import opamp.proto.ServerToAgentFlags;

/**
 * This class is internal and is hence not for public use. Its APIs are unstable and can change at
 * any time.
 */
public final class OpampClientImpl
    implements OpampClient, ObservableState.Listener, RequestService.Callback, Supplier<Request> {
  private final RequestService requestService;
  private final AgentToServerAppenders appenders;
  private final OpampClientState state;
  private final RecipeManager recipeManager;
  private final AtomicBoolean hasStopped = new AtomicBoolean(false);
  private final Callbacks callbacks;

  /** Fields that must always be sent. */
  private static final List<Field> REQUIRED_FIELDS;

  /**
   * Fields that should only be sent in the first message and then omitted in following messages,
   * unless their value changes or the server requests a full message.
   *
   * <p>Refer to <a
   * href="https://github.com/open-telemetry/opamp-spec/blob/main/specification.md#agent-status-compression">the
   * docs</a> for more details.
   */
  private static final List<Field> COMPRESSABLE_FIELDS;

  static {
    // Required fields init
    List<Field> constantFields = new ArrayList<>();
    constantFields.add(Field.INSTANCE_UID);
    constantFields.add(Field.SEQUENCE_NUM);
    constantFields.add(Field.CAPABILITIES);
    REQUIRED_FIELDS = Collections.unmodifiableList(constantFields);

    // Compressable fields init
    List<Field> compressableFields = new ArrayList<>();
    compressableFields.add(Field.AGENT_DESCRIPTION);
    compressableFields.add(Field.CUSTOM_CAPABILITIES);
    compressableFields.add(Field.HEALTH);
    compressableFields.add(Field.EFFECTIVE_CONFIG);
    compressableFields.add(Field.REMOTE_CONFIG_STATUS);
    COMPRESSABLE_FIELDS = Collections.unmodifiableList(compressableFields);
  }

  public static OpampClientImpl create(
      RequestService requestService, OpampClientState state, Callbacks callbacks) {
    AgentToServerAppenders appenders =
        new AgentToServerAppenders(
            AgentDescriptionAppender.create(state.agentDescription),
            EffectiveConfigAppender.create(state.effectiveConfig),
            RemoteConfigStatusAppender.create(state.remoteConfigStatus),
            SequenceNumberAppender.create(state.sequenceNum),
            CapabilitiesAppender.create(state.capabilities),
            CustomCapabilitiesAppender.create(state.customCapabilities),
            HealthAppender.create(state.health),
            InstanceUidAppender.create(state.instanceUid),
            FlagsAppender.create(state.flags),
            AgentDisconnectAppender.create());
    OpampClientImpl client =
        new OpampClientImpl(
            requestService, appenders, state, RecipeManager.create(REQUIRED_FIELDS), callbacks);

    // Start. The full status must be pending before the service can build the first request.
    client.disableCompression();
    requestService.start(client, client);
    client.startObservingStateChange();
    requestService.sendRequest();

    return client;
  }

  private OpampClientImpl(
      RequestService requestService,
      AgentToServerAppenders appenders,
      OpampClientState state,
      RecipeManager recipeManager,
      Callbacks callbacks) {
    this.requestService = requestService;
    this.appenders = appenders;
    this.state = state;
    this.recipeManager = recipeManager;
    this.callbacks = callbacks;
  }

  @Override
  public void close() {
    if (hasStopped.compareAndSet(false, true)) {
      stopObservingStateChange();
      prepareDisconnectRequest();
      requestService.stop();
    }
  }

  @Override
  public void setAgentDescription(@Nonnull AgentDescription agentDescription) {
    if (state.agentDescription.set(agentDescription)) {
      addFieldAndSend(Field.AGENT_DESCRIPTION);
    }
  }

  @Override
  public void setRemoteConfigStatus(@Nonnull RemoteConfigStatus remoteConfigStatus) {
    verifyCapability(AgentCapabilities.AgentCapabilities_ReportsRemoteConfig);
    if (state.remoteConfigStatus.set(remoteConfigStatus)) {
      addFieldAndSend(Field.REMOTE_CONFIG_STATUS);
    }
  }

  @Override
  public void setHealth(@Nonnull ComponentHealth health) {
    verifyCapability(AgentCapabilities.AgentCapabilities_ReportsHealth);
    if (state.health.set(health)) {
      addFieldAndSend(Field.HEALTH);
    }
  }

  @Override
  public void onConnectionOpened() {
    // The server may not have received the last messages of the previous connection.
    recipeManager.restoreUnconfirmedFields();
  }

  @Override
  public void onConnectionSuccess() {
    callbacks.onConnect(this);
  }

  @Override
  public void onConnectionFailed(Throwable throwable) {
    // The server may not have received the requests sent since its last response.
    recipeManager.restoreUnconfirmedFields();
    callbacks.onConnectFailed(this, throwable);
  }

  @Override
  public void onRequestSuccess(Response response) {
    recipeManager.confirmDelivery();
    if (response == null) {
      return;
    }

    handleResponsePayload(response.getServerToAgent());
  }

  @Override
  public void onRequestFailed(Throwable throwable) {
    recipeManager.restoreUnconfirmedFields();
    if (throwable instanceof OpampServerResponseException) {
      ServerErrorResponse errorResponse = ((OpampServerResponseException) throwable).errorResponse;
      callbacks.onErrorResponse(this, errorResponse);
    }
  }

  private void handleResponsePayload(ServerToAgent response) {
    int reportFullState = ServerToAgentFlags.ServerToAgentFlags_ReportFullState.getValue();
    if ((response.flags & reportFullState) == reportFullState) {
      disableCompression();
    }
    handleAgentIdentification(response);

    boolean notifyOnMessage = false;
    MessageData.Builder messageBuilder = MessageData.builder();

    if (response.remote_config != null) {
      notifyOnMessage = true;
      messageBuilder.setRemoteConfig(response.remote_config);
    }

    if (response.custom_message != null) {
      notifyOnMessage = true;
      messageBuilder.setCustomMessage(response.custom_message);
    }

    if (notifyOnMessage) {
      callbacks.onMessage(this, messageBuilder.build());
    }
  }

  private void handleAgentIdentification(ServerToAgent response) {
    if (response.agent_identification != null) {
      ByteString newInstanceUid = response.agent_identification.new_instance_uid;
      if (newInstanceUid.size() > 0) {
        state.instanceUid.set(newInstanceUid.toByteArray());
      }
    }
  }

  private void disableCompression() {
    recipeManager.next().addAllFields(COMPRESSABLE_FIELDS);
  }

  private void prepareDisconnectRequest() {
    recipeManager.next().addField(Field.AGENT_DISCONNECT);
  }

  @Override
  public Request get() {
    AgentToServer.Builder builder = new AgentToServer.Builder();
    for (Field field : recipeManager.next().build().getFields()) {
      appenders.getForField(field).appendTo(builder);
    }
    Request request = Request.create(builder.build());
    state.sequenceNum.increment();
    return request;
  }

  private void startObservingStateChange() {
    for (State<?> state : state.getAll()) {
      if (state instanceof ObservableState) {
        ((ObservableState<?>) state).addListener(this);
      }
    }
  }

  private void stopObservingStateChange() {
    for (State<?> state : state.getAll()) {
      if (state instanceof ObservableState) {
        ((ObservableState<?>) state).removeListener(this);
      }
    }
  }

  @Override
  public void onStateUpdate(Field type) {
    addFieldAndSend(type);
  }

  private void addFieldAndSend(Field field) {
    recipeManager.next().addField(field);
    requestService.sendRequest();
  }

  private void verifyCapability(AgentCapabilities capabilityToCheck) {
    if ((state.capabilities.mustGet() & capabilityToCheck.getValue()) == 0) {
      throw new IllegalStateException(
          "Required capability " + capabilityToCheck + " is not enabled");
    }
  }
}
