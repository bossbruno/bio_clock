import 'package:bio_clock/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  const api = MethodChannel('bioclock/attendance');
  TestWidgetsFlutterBinding.ensureInitialized();
  late List<String> calls;
  late bool configured;
  late bool reject;
  setUp(() {
    calls = [];
    configured = true;
    reject = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(api, (call) async {
          calls.add(call.method);
          if (call.method == 'adminStatus') return {'configured': configured};
          if (call.method == 'adminLogin' && reject) {
            throw PlatformException(
              code: 'attendance',
              message: 'Invalid administrator name or password.',
            );
          }
          return null;
        });
  });
  tearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(api, null),
  );
  testWidgets(
    'enrol is gated, wrong password cannot open it, session expires',
    (tester) async {
      await tester.pumpWidget(const BioClock());
      expect(find.text('History'), findsNothing);
      expect(find.text('Workers'), findsNothing);
      await tester.tap(find.text('Enrol'));
      await tester.pumpAndSettle();
      expect(find.text('Start enrolment'), findsNothing);
      reject = true;
      await tester.tap(find.text('Unlock'));
      await tester.pumpAndSettle();
      expect(
        find.text('Invalid administrator name or password.'),
        findsOneWidget,
      );
      expect(find.text('Staff ID'), findsNothing);
      reject = false;
      await tester.tap(find.text('Unlock'));
      await tester.pumpAndSettle();
      expect(find.text('Staff ID'), findsOneWidget);
      await tester.pump(const Duration(minutes: 5));
      await tester.pumpAndSettle();
      expect(find.text('Staff ID'), findsNothing);
      expect(calls, contains('adminLock'));
    },
  );
  testWidgets('first setup requires matching password and unlocks offline', (
    tester,
  ) async {
    configured = false;
    await tester.pumpWidget(const BioClock());
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Create admin account'));
    await tester.tap(find.text('Create admin account'));
    await tester.pumpAndSettle();
    expect(calls, isNot(contains('adminSetup')));
    await tester.enterText(find.byType(TextField).at(0), 'manager');
    await tester.enterText(
      find.byType(TextField).at(1),
      'sample-admin-password',
    );
    await tester.enterText(
      find.byType(TextField).at(2),
      'sample-admin-password',
    );
    tester.testTextInput.hide();
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.ensureVisible(find.text('Create admin account'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Create admin account'));
    await tester.pumpAndSettle();
    expect(calls, contains('adminSetup'));
    expect(find.text('Staff ID'), findsOneWidget);
    await tester.tap(find.text('Clock'));
    await tester.pumpAndSettle();
    expect(find.text('Staff ID'), findsNothing);
  });
  testWidgets('connection settings require admin authentication', (
    tester,
  ) async {
    await tester.pumpWidget(const BioClock());
    await tester.tap(find.byTooltip('Admin connection'));
    await tester.pumpAndSettle();
    expect(find.text('Admin sign in'), findsOneWidget);
    expect(calls, isNot(contains('syncStatus')));
  });
}
