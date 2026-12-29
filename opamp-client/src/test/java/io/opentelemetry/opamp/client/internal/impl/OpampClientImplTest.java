/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.opamp.client.internal.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import io.opentelemetry.opamp.client.OpampClient;
import io.opentelemetry.opamp.client.OpampClientBuilder;
import io.opentelemetry.opamp.client.internal.connectivity.http.HttpSender;
import io.opentelemetry.opamp.client.internal.connectivity.http.OkHttpSender;
import io.opentelemetry.opamp.client.internal.connectivity.websocket.WebSocket;
import io.opentelemetry.opamp.client.internal.request.Request;
import io.opentelemetry.opamp.client.internal.request.service.HttpRequestService;
import io.opentelemetry.opamp.client.internal.request.service.WebSocketRequestService;
import io.opentelemetry.opamp.client.internal.response.MessageData;
import io.opentelemetry.opamp.client.internal.state.State;
import io.opentelemetry.opamp.client.request.service.RequestService;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.annotation.Nonnull;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.junit5.StartStop;
import okio.Buffer;
import okio.ByteString;
import opamp.proto.AgentCapabilities;
import opamp.proto.AgentConfigFile;
import opamp.proto.AgentConfigMap;
import opamp.proto.AgentDescription;
import opamp.proto.AgentIdentification;
import opamp.proto.AgentRemoteConfig;
import opamp.proto.AgentToServer;
import opamp.proto.AgentToServerFlags;
import opamp.proto.AnyValue;
import opamp.proto.ComponentHealth;
import opamp.proto.CustomCapabilities;
import opamp.proto.CustomMessage;
import opamp.proto.EffectiveConfig;
import opamp.proto.KeyValue;
import opamp.proto.RemoteConfigStatus;
import opamp.proto.RemoteConfigStatuses;
import opamp.proto.ServerErrorResponse;
import opamp.proto.ServerToAgent;
import opamp.proto.ServerToAgentFlags;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OpampClientImplTest {
  private RequestService requestService;
  private OpampClientState state;
  private OpampClientImpl client;
  private TestEffectiveConfig effectiveConfig;
  private ComponentHealth initialHealth;
  private CustomCapabilities customCapabilities;
  private TestCallbacks callbacks;
  @StartStop private final MockWebServer server = new MockWebServer();

  @BeforeEach
  void setUp() {
    effectiveConfig =
        new TestEffectiveConfig(
            new EffectiveConfig.Builder()
                .config_map(createAgentConfigMap("first", "first content"))
                .build());
    initialHealth =
        new ComponentHealth.Builder()
            .healthy(true)
            .start_time_unix_nano(123L)
            .status("running")
            .status_time_unix_nano(456L)
            .build();
    customCapabilities = null;
    requestService = createHttpService();
  }

  @AfterEach
  void tearDown() {
    client.close();
  }

  @Test
  void verifyFieldsSent() {
    // Check first request
    ServerToAgent response = new ServerToAgent.Builder().build();
    RecordedRequest firstRequest =
        initializeClient(
            response,
            AgentCapabilities.AgentCapabilities_ReportsStatus,
            AgentCapabilities.AgentCapabilities_ReportsEffectiveConfig,
            AgentCapabilities.AgentCapabilities_ReportsRemoteConfig,
            AgentCapabilities.AgentCapabilities_ReportsHealth);
    AgentToServer firstMessage = getAgentToServerMessage(firstRequest);

    // Required first request fields
    assertThat(firstMessage.instance_uid).isNotNull();
    assertThat(firstMessage.sequence_num).isEqualTo(1);
    assertThat(firstMessage.capabilities).isEqualTo(state.capabilities.get());
    assertThat(firstMessage.agent_description).isEqualTo(state.agentDescription.get());
    assertThat(firstMessage.health).isEqualTo(initialHealth);
    assertThat(firstMessage.effective_config).isEqualTo(state.effectiveConfig.get());
    assertThat(firstMessage.remote_config_status).isEqualTo(state.remoteConfigStatus.get());

    // Check second request
    enqueueServerToAgentResponse(response);
    RemoteConfigStatus remoteConfigStatus =
        new RemoteConfigStatus.Builder()
            .status(RemoteConfigStatuses.RemoteConfigStatuses_APPLYING)
            .build();
    client.setRemoteConfigStatus(remoteConfigStatus);

    RecordedRequest secondRequest = takeRequest();
    AgentToServer secondMessage = getAgentToServerMessage(secondRequest);

    // Verify only changed and required fields are present
    assertThat(secondMessage.instance_uid).isNotNull();
    assertThat(secondMessage.sequence_num).isEqualTo(2);
    assertThat(secondMessage.capabilities).isEqualTo(state.capabilities.get());
    assertThat(secondMessage.agent_description).isNull();
    assertThat(secondMessage.health).isNull();
    assertThat(secondMessage.effective_config).isNull();
    assertThat(secondMessage.remote_config_status).isEqualTo(remoteConfigStatus);

    // Check state observing
    enqueueServerToAgentResponse(response);
    EffectiveConfig otherConfig =
        new EffectiveConfig.Builder()
            .config_map(createAgentConfigMap("other", "other value"))
            .build();
    effectiveConfig.config = otherConfig;
    effectiveConfig.notifyUpdate();

    // Check third request
    RecordedRequest thirdRequest = takeRequest();
    AgentToServer thirdMessage = getAgentToServerMessage(thirdRequest);

    assertThat(thirdMessage.instance_uid).isNotNull();
    assertThat(thirdMessage.sequence_num).isEqualTo(3);
    assertThat(thirdMessage.capabilities).isEqualTo(state.capabilities.get());
    assertThat(thirdMessage.agent_description).isNull();
    assertThat(thirdMessage.health).isNull();
    assertThat(thirdMessage.remote_config_status).isNull();
    assertThat(thirdMessage.effective_config)
        .isEqualTo(otherConfig); // it was changed via observable state

    // Check when the server requests for all fields

    ServerToAgent reportFullState =
        new ServerToAgent.Builder()
            .flags(ServerToAgentFlags.ServerToAgentFlags_ReportFullState.getValue())
            .build();
    enqueueServerToAgentResponse(reportFullState);
    requestService.sendRequest();
    takeRequest(); // Notifying the client to send all fields next time

    // Request with all fields
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();

    AgentToServer fullRequestedMessage = getAgentToServerMessage(takeRequest());

    // Required first request fields
    assertThat(fullRequestedMessage.instance_uid).isNotNull();
    assertThat(fullRequestedMessage.sequence_num).isEqualTo(5);
    assertThat(fullRequestedMessage.capabilities).isEqualTo(state.capabilities.get());
    assertThat(fullRequestedMessage.agent_description).isEqualTo(state.agentDescription.get());
    assertThat(fullRequestedMessage.health).isEqualTo(state.health.get());
    assertThat(fullRequestedMessage.effective_config).isEqualTo(state.effectiveConfig.get());
    assertThat(fullRequestedMessage.remote_config_status).isEqualTo(state.remoteConfigStatus.get());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void verifyFirstWebSocketMessageContainsFullStatus(boolean handshakeCompletesDuringStart) {
    TestWebSocket webSocket = new TestWebSocket(handshakeCompletesDuringStart);
    requestService = WebSocketRequestService.create(webSocket);
    state = createState();
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.name", "my-service");
    state.agentDescription.set(agentDescription);
    callbacks = spy(new TestCallbacks());

    client = OpampClientImpl.create(requestService, state, callbacks);
    webSocket.completeHandshake();

    assertThat(webSocket.sentMessages).isNotEmpty();
    AgentToServer firstMessage = webSocket.sentMessages.get(0);
    assertThat(firstMessage.sequence_num).isEqualTo(1);
    assertThat(firstMessage.agent_description).isEqualTo(agentDescription);
    assertThat(firstMessage.health).isEqualTo(initialHealth);
    assertThat(firstMessage.effective_config).isEqualTo(state.effectiveConfig.get());
  }

  @Test
  void verifyWebSocketChangesWhileDisconnectedAreSentOnReconnect() {
    TestWebSocket webSocket = new TestWebSocket(/* completeHandshakeOnOpen= */ true);
    requestService = WebSocketRequestService.create(webSocket);
    state = createState();
    callbacks = spy(new TestCallbacks());
    client = OpampClientImpl.create(requestService, state, callbacks);
    long lastSequenceNum = webSocket.lastMessage().sequence_num;

    webSocket.startClosing();
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.name", "other-service");
    client.setAgentDescription(agentDescription);
    webSocket.completeHandshake();

    AgentToServer reconnectMessage = webSocket.lastMessage();
    assertThat(reconnectMessage.agent_description).isEqualTo(agentDescription);
    assertThat(reconnectMessage.sequence_num).isEqualTo(lastSequenceNum + 1);
  }

  @Test
  void verifyRefusedWebSocketSendKeepsFieldsForNextMessage() {
    TestWebSocket webSocket = new TestWebSocket(/* completeHandshakeOnOpen= */ true);
    requestService = WebSocketRequestService.create(webSocket);
    state = createState();
    callbacks = spy(new TestCallbacks());
    client = OpampClientImpl.create(requestService, state, callbacks);

    // The socket stops accepting messages before the service is told that it is closing.
    webSocket.isOpen = false;
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.name", "other-service");
    client.setAgentDescription(agentDescription);
    webSocket.startClosing();
    webSocket.completeHandshake();

    assertThat(webSocket.lastMessage().agent_description).isEqualTo(agentDescription);
  }

  @Test
  void verifyLostWebSocketConnectionKeepsFieldsForNextMessage() {
    TestWebSocket webSocket = new TestWebSocket(/* completeHandshakeOnOpen= */ true);
    requestService = WebSocketRequestService.create(webSocket);
    state = createState();
    callbacks = spy(new TestCallbacks());
    client = OpampClientImpl.create(requestService, state, callbacks);
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.name", "other-service");
    client.setAgentDescription(agentDescription);

    // The socket accepted the message, but there is no way to know if the server received it.
    webSocket.fail(new IOException("Connection reset"));
    webSocket.completeHandshake();

    assertThat(webSocket.lastMessage().agent_description).isEqualTo(agentDescription);

    // The connection is working again, so do not keep it.
    requestService.sendRequest();
    assertThat(webSocket.lastMessage().agent_description).isNull();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void verifyLostWebSocketConnectionKeepsFieldsOfAllUnansweredMessages(boolean closedByServer) {
    TestWebSocket webSocket = new TestWebSocket(/* completeHandshakeOnOpen= */ true);
    requestService = WebSocketRequestService.create(webSocket);
    state = createState();
    callbacks = spy(new TestCallbacks());
    client = OpampClientImpl.create(requestService, state, callbacks);
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.name", "other-service");
    client.setAgentDescription(agentDescription);
    assertThat(webSocket.lastMessage().effective_config).isNull();

    // Neither the full status nor the message after it got a response from the server.
    if (closedByServer) {
      webSocket.startClosing();
    } else {
      webSocket.fail(new IOException("Connection reset"));
    }
    webSocket.completeHandshake();

    AgentToServer message = webSocket.lastMessage();
    assertThat(message.agent_description).isEqualTo(agentDescription);
    assertThat(message.effective_config).isEqualTo(state.effectiveConfig.get());
    assertThat(message.remote_config_status).isEqualTo(state.remoteConfigStatus.get());
  }

  @Test
  void verifyCustomCapabilitiesSent() {
    customCapabilities = createCustomCapabilities("com.example.pause", "com.example.discovery");

    RecordedRequest firstRequest = initializeClient();

    assertThat(getAgentToServerMessage(firstRequest).custom_capabilities)
        .isEqualTo(customCapabilities);

    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();

    assertThat(getAgentToServerMessage(takeRequest()).custom_capabilities).isNull();

    ServerToAgent reportFullState =
        new ServerToAgent.Builder()
            .flags(ServerToAgentFlags.ServerToAgentFlags_ReportFullState.getValue())
            .build();
    enqueueServerToAgentResponse(reportFullState);
    requestService.sendRequest();
    takeRequest();

    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();

    assertThat(getAgentToServerMessage(takeRequest()).custom_capabilities)
        .isEqualTo(customCapabilities);
  }

  @Test
  void builderReportsCustomCapabilities() {
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    callbacks = spy(new TestCallbacks());

    client =
        (OpampClientImpl)
            OpampClient.builder()
                .setRequestService(requestService)
                .addCustomCapability("com.example.pause")
                .addCustomCapability("com.example.discovery")
                .build(callbacks);

    assertThat(getAgentToServerMessage(takeRequest()).custom_capabilities.capabilities)
        .containsExactlyInAnyOrder("com.example.pause", "com.example.discovery");
  }

  @ParameterizedTest
  @CsvSource({"false, false", "true, false", "false, true", "true, true"})
  void builderReportsStatusOnEveryMessage(
      boolean enableRemoteConfig, boolean enableOtherCapabilities) {
    OpampClientBuilder builder = OpampClient.builder().setRequestService(requestService);
    long expectedCapabilities = AgentCapabilities.AgentCapabilities_ReportsStatus.getValue();
    if (enableRemoteConfig) {
      builder.enableRemoteConfig();
      expectedCapabilities |=
          AgentCapabilities.AgentCapabilities_AcceptsRemoteConfig.getValue()
              | AgentCapabilities.AgentCapabilities_ReportsRemoteConfig.getValue();
    }
    if (enableOtherCapabilities) {
      builder.enableEffectiveConfigReporting().enableHealthReporting(initialHealth);
      expectedCapabilities |=
          AgentCapabilities.AgentCapabilities_ReportsEffectiveConfig.getValue()
              | AgentCapabilities.AgentCapabilities_ReportsHealth.getValue();
    }

    ServerToAgent response = new ServerToAgent.Builder().build();
    enqueueServerToAgentResponse(response);
    callbacks = spy(new TestCallbacks());
    client = (OpampClientImpl) builder.build(callbacks);
    assertThat(getAgentToServerMessage(takeRequest()).capabilities).isEqualTo(expectedCapabilities);

    enqueueServerToAgentResponse(response);
    requestService.sendRequest();
    assertThat(getAgentToServerMessage(takeRequest()).capabilities).isEqualTo(expectedCapabilities);

    enqueueServerToAgentResponse(response);
    client.close();
    AgentToServer disconnect = getAgentToServerMessage(takeRequest());
    assertThat(disconnect.agent_disconnect).isNotNull();
    assertThat(disconnect.capabilities).isEqualTo(expectedCapabilities);
  }

  @Test
  void verifyStop() {
    initializeClient();

    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.close();

    AgentToServer agentToServerMessage = getAgentToServerMessage(takeRequest());
    assertThat(agentToServerMessage.agent_disconnect).isNotNull();
  }

  @Test
  void onSuccess_withChangesToReport_notifyCallbackOnMessage() {
    initializeClient();
    AgentRemoteConfig remoteConfig =
        new AgentRemoteConfig.Builder()
            .config(createAgentConfigMap("someKey", "someValue"))
            .build();
    ServerToAgent serverToAgent = new ServerToAgent.Builder().remote_config(remoteConfig).build();
    enqueueServerToAgentResponse(serverToAgent);

    // Force request
    requestService.sendRequest();

    // Await for onMessage call
    await().atMost(Duration.ofSeconds(5)).until(() -> callbacks.onMessageCalls.get() == 1);

    verify(callbacks)
        .onMessage(client, MessageData.builder().setRemoteConfig(remoteConfig).build());
  }

  @Test
  void onSuccess_withCustomMessage_notifyCallbackOnMessage() {
    initializeClient();
    CustomMessage customMessage =
        new CustomMessage.Builder()
            .capability("com.example.pause")
            .type("pause")
            .data(ByteString.encodeUtf8("payload"))
            .build();
    ServerToAgent serverToAgent = new ServerToAgent.Builder().custom_message(customMessage).build();
    enqueueServerToAgentResponse(serverToAgent);

    // Force request
    requestService.sendRequest();

    // Await for onMessage call
    await().atMost(Duration.ofSeconds(5)).until(() -> callbacks.onMessageCalls.get() > 0);

    verify(callbacks)
        .onMessage(client, MessageData.builder().setCustomMessage(customMessage).build());
  }

  @Test
  void onSuccess_withNoChangesToReport_doNotNotifyCallbackOnMessage() {
    initializeClient();
    ServerToAgent serverToAgent = new ServerToAgent.Builder().build();
    enqueueServerToAgentResponse(serverToAgent);

    // Force request
    requestService.sendRequest();

    // Giving some time for the callback to get called
    await().during(Duration.ofSeconds(1));

    verify(callbacks, never()).onMessage(eq(client), any());
  }

  @Test
  void verifyAgentDescriptionSetter() {
    initializeClient();
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.name", "My service");

    // Update when changed
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.setAgentDescription(agentDescription);
    assertThat(takeRequest()).isNotNull();

    // Ignore when the provided value is the same as the current one
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.setAgentDescription(agentDescription);
    assertThat(takeRequest()).isNull();
  }

  @Test
  void verifyRemoteConfigStatusSetter() {
    initializeClient(AgentCapabilities.AgentCapabilities_ReportsRemoteConfig);
    RemoteConfigStatus remoteConfigStatus =
        getRemoteConfigStatus(RemoteConfigStatuses.RemoteConfigStatuses_APPLYING);

    // Update when changed
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.setRemoteConfigStatus(remoteConfigStatus);
    assertThat(takeRequest()).isNotNull();

    // Ignore when the provided value is the same as the current one
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.setRemoteConfigStatus(remoteConfigStatus);
    assertThat(takeRequest()).isNull();
  }

  @Test
  void verifyRemoteConfigStatusSetter_throwsExceptionWhenCapabilityNotEnabled() {
    initializeClient();
    RemoteConfigStatus remoteConfigStatus =
        getRemoteConfigStatus(RemoteConfigStatuses.RemoteConfigStatuses_APPLYING);

    Exception exception =
        assertThrows(
            IllegalStateException.class, () -> client.setRemoteConfigStatus(remoteConfigStatus));
    assertThat(exception.getMessage())
        .contains(AgentCapabilities.AgentCapabilities_ReportsRemoteConfig.toString());
  }

  @Test
  void verifyHealthSetter() {
    initializeClient(AgentCapabilities.AgentCapabilities_ReportsHealth);
    ComponentHealth health =
        new ComponentHealth.Builder()
            .healthy(false)
            .start_time_unix_nano(0L)
            .last_error("failed")
            .status("failed")
            .status_time_unix_nano(789L)
            .build();

    // Update when changed
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.setHealth(health);
    assertThat(getAgentToServerMessage(takeRequest()).health).isEqualTo(health);

    // Ignore when the provided value is the same as the current one
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    client.setHealth(health);
    assertThat(takeRequest()).isNull();
  }

  @Test
  void verifyHealthSetter_throwsExceptionWhenCapabilityNotEnabled() {
    initializeClient();
    ComponentHealth health = new ComponentHealth.Builder().build();

    Exception exception = assertThrows(IllegalStateException.class, () -> client.setHealth(health));
    assertThat(exception.getMessage())
        .contains(AgentCapabilities.AgentCapabilities_ReportsHealth.toString());
  }

  @Test
  void onConnectionSuccessful_notifyCallback() {
    initializeClient();

    await().atMost(Duration.ofSeconds(5)).until(() -> callbacks.onConnectCalls.get() == 1);

    verify(callbacks).onConnect(client);
    verify(callbacks, never()).onConnectFailed(eq(client), any());
  }

  @Test
  void onFailedResponse_keepFieldsForNextRequest() {
    initializeClient();

    // Mock failed request
    server.enqueue(new MockResponse.Builder().code(404).build());

    // Adding a non-constant field
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.namespace", "something");
    client.setAgentDescription(agentDescription);

    // Assert first request contains it
    assertThat(getAgentToServerMessage(takeRequest()).agent_description)
        .isEqualTo(agentDescription);

    // Since it failed, send the agent description field in the next request
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();
    assertThat(getAgentToServerMessage(takeRequest()).agent_description)
        .isEqualTo(agentDescription);

    // When there's no failure, do not keep it.
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();
    assertThat(getAgentToServerMessage(takeRequest()).agent_description).isNull();
  }

  @Test
  void onConnectionFailed_keepFullStatusOfFirstRequest() {
    TestHttpSender httpSender = createHttpSender(/* reachable= */ false);
    requestService = new TestHttpRequestService(HttpRequestService.create(httpSender));
    state = createState();
    callbacks = spy(new TestCallbacks());
    client = OpampClientImpl.create(requestService, state, callbacks);
    // The fields must survive more than one failure in a row.
    awaitConnectFailedCalls(1);
    requestService.sendRequest();
    awaitConnectFailedCalls(2);

    httpSender.reachable = true;
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();

    AgentToServer firstReceivedMessage = getAgentToServerMessage(takeRequest());
    assertThat(firstReceivedMessage.sequence_num).isEqualTo(3);
    assertThat(firstReceivedMessage.agent_description).isEqualTo(state.agentDescription.get());
    assertThat(firstReceivedMessage.health).isEqualTo(initialHealth);
    assertThat(firstReceivedMessage.effective_config).isEqualTo(state.effectiveConfig.get());
    assertThat(firstReceivedMessage.remote_config_status).isEqualTo(state.remoteConfigStatus.get());
  }

  @Test
  void onConnectionFailed_keepFieldsForNextRequest() {
    TestHttpSender httpSender = createHttpSender(/* reachable= */ true);
    requestService = new TestHttpRequestService(HttpRequestService.create(httpSender));
    initializeClient();

    httpSender.reachable = false;
    AgentDescription agentDescription =
        getAgentDescriptionWithOneIdentifyingValue("service.namespace", "something");
    client.setAgentDescription(agentDescription);
    awaitConnectFailedCalls(1);

    // Since the connection failed, send the agent description field in the next request
    httpSender.reachable = true;
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();
    AgentToServer nextMessage = getAgentToServerMessage(takeRequest());
    assertThat(nextMessage.agent_description).isEqualTo(agentDescription);
    // Only the fields of the failed request are sent again, not the full status.
    assertThat(nextMessage.health).isNull();

    // When there's no failure, do not keep it.
    enqueueServerToAgentResponse(new ServerToAgent.Builder().build());
    requestService.sendRequest();
    assertThat(getAgentToServerMessage(takeRequest()).agent_description).isNull();
  }

  @Test
  void onFailedResponse_withServerErrorData_notifyCallback() {
    initializeClient();

    ServerErrorResponse errorResponse = new ServerErrorResponse.Builder().build();
    enqueueServerToAgentResponse(new ServerToAgent.Builder().error_response(errorResponse).build());

    // Force request
    requestService.sendRequest();

    await().atMost(Duration.ofSeconds(5)).until(() -> callbacks.onErrorResponseCalls.get() == 1);

    verify(callbacks).onErrorResponse(client, errorResponse);
    verify(callbacks, never()).onMessage(eq(client), any());
  }

  @Test
  void onConnectionFailed_notifyCallback() {
    initializeClient();
    Throwable throwable = new Throwable();

    client.onConnectionFailed(throwable);

    verify(callbacks).onConnectFailed(client, throwable);
  }

  @Test
  void whenServerProvidesNewInstanceUid_useIt() {
    initializeClient();
    byte[] initialUid = state.instanceUid.get();

    byte[] serverProvidedUid = new byte[] {1, 2, 3};
    ServerToAgent response =
        new ServerToAgent.Builder()
            .agent_identification(
                new AgentIdentification.Builder()
                    .new_instance_uid(ByteString.of(serverProvidedUid))
                    .build())
            .build();

    enqueueServerToAgentResponse(response);
    requestService.sendRequest();

    await().atMost(Duration.ofSeconds(5)).until(() -> state.instanceUid.get() != initialUid);

    assertThat(state.instanceUid.get()).isEqualTo(serverProvidedUid);
  }

  @NotNull
  private OpampClientState createState(AgentCapabilities... enabledCapabilities) {
    long capabilities = 0;
    for (AgentCapabilities capability : enabledCapabilities) {
      capabilities |= capability.getValue();
    }

    return new OpampClientState(
        new State.RemoteConfigStatus(
            getRemoteConfigStatus(RemoteConfigStatuses.RemoteConfigStatuses_UNSET)),
        new State.SequenceNum(1L),
        new State.AgentDescription(new AgentDescription.Builder().build()),
        new State.Capabilities(capabilities),
        new State.CustomCapabilities(customCapabilities),
        new State.Health(initialHealth),
        new State.InstanceUid(new byte[] {1, 2, 3}),
        new State.Flags((long) AgentToServerFlags.AgentToServerFlags_Unspecified.getValue()),
        effectiveConfig);
  }

  private static AgentToServer getAgentToServerMessage(RecordedRequest request) {
    try {
      return AgentToServer.ADAPTER.decode(Objects.requireNonNull(request.getBody()));
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  private RecordedRequest takeRequest() {
    try {
      return server.takeRequest(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      throw new RuntimeException(e);
    }
  }

  private void enqueueServerToAgentResponse(ServerToAgent response) {
    server.enqueue(getMockResponse(response));
  }

  @Nonnull
  private static MockResponse getMockResponse(ServerToAgent response) {
    Buffer bodyBuffer = new Buffer();
    bodyBuffer.write(response.encode());
    return new MockResponse.Builder().code(200).body(bodyBuffer).build();
  }

  private static RemoteConfigStatus getRemoteConfigStatus(RemoteConfigStatuses status) {
    return new RemoteConfigStatus.Builder().status(status).build();
  }

  private static AgentConfigMap createAgentConfigMap(String key, String content) {
    Map<String, AgentConfigFile> keyToFile = new HashMap<>();
    keyToFile.put(key, new AgentConfigFile.Builder().body(ByteString.encodeUtf8(content)).build());
    return new AgentConfigMap.Builder().config_map(keyToFile).build();
  }

  private static CustomCapabilities createCustomCapabilities(String... capabilities) {
    return new CustomCapabilities.Builder().capabilities(Arrays.asList(capabilities)).build();
  }

  private static AgentDescription getAgentDescriptionWithOneIdentifyingValue(
      String key, String value) {
    KeyValue keyValue =
        new KeyValue.Builder()
            .key(key)
            .value(new AnyValue.Builder().string_value(value).build())
            .build();
    List<KeyValue> keyValues = new ArrayList<>();
    keyValues.add(keyValue);
    return new AgentDescription.Builder().identifying_attributes(keyValues).build();
  }

  private RecordedRequest initializeClient(AgentCapabilities... enabledCapabilities) {
    return initializeClient(new ServerToAgent.Builder().build(), enabledCapabilities);
  }

  private RecordedRequest initializeClient(
      ServerToAgent initialResponse, AgentCapabilities... enabledCapabilities) {
    // Prepare first request on start
    enqueueServerToAgentResponse(initialResponse);

    state = createState(enabledCapabilities);
    callbacks = spy(new TestCallbacks());
    client = OpampClientImpl.create(requestService, state, callbacks);

    return takeRequest();
  }

  private static class TestEffectiveConfig extends State.EffectiveConfig {
    private opamp.proto.EffectiveConfig config;

    TestEffectiveConfig(opamp.proto.EffectiveConfig initialValue) {
      config = initialValue;
    }

    @Override
    public opamp.proto.EffectiveConfig get() {
      return config;
    }
  }

  private void awaitConnectFailedCalls(int expectedCalls) {
    await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> callbacks.onConnectFailedCalls.get() == expectedCalls);
  }

  private TestHttpSender createHttpSender(boolean reachable) {
    return new TestHttpSender(OkHttpSender.create(server.url("/v1/opamp").toString()), reachable);
  }

  /** Fails like a sender without network while it is not reachable. */
  private static class TestHttpSender implements HttpSender {
    private final HttpSender delegate;
    private volatile boolean reachable;

    private TestHttpSender(HttpSender delegate, boolean reachable) {
      this.delegate = delegate;
      this.reachable = reachable;
    }

    @Override
    public Response send(BodyWriter writer, int contentLength) throws IOException {
      if (!reachable) {
        throw new IOException("Connection refused");
      }
      return delegate.send(writer, contentLength);
    }
  }

  private RequestService createHttpService() {
    return new TestHttpRequestService(
        HttpRequestService.create(OkHttpSender.create(server.url("/v1/opamp").toString())));
  }

  private static class TestHttpRequestService implements RequestService {
    private final HttpRequestService delegate;

    private TestHttpRequestService(HttpRequestService delegate) {
      this.delegate = delegate;
    }

    @Override
    public void start(Callback callback, Supplier<Request> requestSupplier) {
      delegate.start(callback, requestSupplier);
    }

    @Override
    public void sendRequest() {
      delegate.sendRequest();
    }

    @Override
    public void stop() {
      // This is to verify agent disconnect field presence for the websocket use case.
      delegate.sendRequest();
      delegate.stop();
    }
  }

  /** Refuses to send until the handshake completes, like {@code OkHttpWebSocket}. */
  private static class TestWebSocket implements WebSocket {
    private final boolean completeHandshakeOnOpen;
    private final List<AgentToServer> sentMessages = new ArrayList<>();
    @Nullable private Listener listener;
    private boolean isOpen;

    private TestWebSocket(boolean completeHandshakeOnOpen) {
      this.completeHandshakeOnOpen = completeHandshakeOnOpen;
    }

    @Override
    public void open(Listener listener) {
      this.listener = listener;
      if (completeHandshakeOnOpen) {
        completeHandshake();
      }
    }

    void completeHandshake() {
      if (!isOpen) {
        isOpen = true;
        Objects.requireNonNull(listener).onOpen();
      }
    }

    void startClosing() {
      isOpen = false;
      Objects.requireNonNull(listener).onClosing();
    }

    void fail(Throwable throwable) {
      isOpen = false;
      Objects.requireNonNull(listener).onFailure(throwable);
    }

    AgentToServer lastMessage() {
      assertThat(sentMessages).isNotEmpty();
      return sentMessages.get(sentMessages.size() - 1);
    }

    @Override
    public void close(int code, @Nullable String reason) {
      isOpen = false;
    }

    @Override
    public boolean send(byte[] request) {
      if (!isOpen) {
        return false;
      }
      try {
        // Skip the one-byte header that precedes each OpAMP WebSocket message.
        sentMessages.add(AgentToServer.ADAPTER.decode(ByteString.of(request).substring(1)));
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
      return true;
    }
  }

  private static class TestCallbacks implements OpampClient.Callbacks {
    private final AtomicInteger onConnectCalls = new AtomicInteger();
    private final AtomicInteger onConnectFailedCalls = new AtomicInteger();
    private final AtomicInteger onErrorResponseCalls = new AtomicInteger();
    private final AtomicInteger onMessageCalls = new AtomicInteger();

    @Override
    public void onConnect(OpampClient client) {
      onConnectCalls.incrementAndGet();
    }

    @Override
    public void onConnectFailed(OpampClient client, @Nullable Throwable throwable) {
      onConnectFailedCalls.incrementAndGet();
    }

    @Override
    public void onErrorResponse(OpampClient client, ServerErrorResponse errorResponse) {
      onErrorResponseCalls.incrementAndGet();
    }

    @Override
    public void onMessage(OpampClient client, MessageData messageData) {
      onMessageCalls.incrementAndGet();
    }
  }
}
