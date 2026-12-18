import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:signalr_netcore/default_reconnect_policy.dart';
import 'package:signalr_netcore/iretry_policy.dart';
import 'package:signalr_netcore/signalr_client.dart';

void main() {
  test('compare Flutter with the Kotlin JVM run on the same hub', () async {
    final url = Platform.environment['KSIGNAL_INTEROP_URL']!;
    final expected = File(Platform.environment['KSIGNAL_TRACE']!).readAsLinesSync();
    final policy = DefaultRetryPolicy();
    final trace = [
      for (var i = 0; i <= 4; i++)
        'retry ${policy.nextRetryDelayInMilliseconds(RetryContext(0, i, Exception()))}',
    ];

    for (final transport in [
      HttpTransportType.WebSockets,
      HttpTransportType.LongPolling,
    ]) {
      var reads = 0;
      final hub = HubConnectionBuilder().withUrl(url, options: HttpConnectionOptions(
        transport: transport,
        requestTimeout: 10000,
        accessTokenFactory: () async => 'test-${++reads}',
      )).build();
      hub.baseUrl = Uri.parse(url).resolve('/backup').toString();
      hub.keepAliveIntervalInMilliseconds = 5000;
      hub.serverTimeoutInMilliseconds = 20000;
      try {
        await hub.start();
        trace.add('${transport.name} ${hub.state!.name}');
        trace.add('${await hub.invoke("Endpoint")}');
        final before = reads;
        trace.add('${await hub.invoke("Echo", args: <Object>["sample"])}');
        trace.add('refreshed ${reads > before}');
      } finally {
        await hub.stop();
      }
      trace.add(hub.state!.name);
    }
    expect(trace, expected);
  });
}
