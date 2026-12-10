import 'package:bio_clock/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('staff details are required before opening the camera', (
    tester,
  ) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('bioclock/attendance'),
          (call) async =>
              call.method == 'adminStatus' ? {'configured': true} : null,
        );
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
            const MethodChannel('bioclock/attendance'),
            null,
          ),
    );
    await tester.pumpWidget(const BioClock());
    expect(find.text('Scan my face'), findsOneWidget);
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Unlock'));
    await tester.pumpAndSettle();
    tester.testTextInput.hide();
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.pumpAndSettle();
    for (
      var i = 0;
      i < 10 && find.text('Start enrolment').hitTestable().evaluate().isEmpty;
      i++
    ) {
      await tester.drag(find.byType(ListView).first, const Offset(0, -200));
      await tester.pumpAndSettle();
    }
    await tester.tap(find.text('Start enrolment').hitTestable());
    await tester.pumpAndSettle();
    expect(find.text('Enter a staff ID and full name.'), findsOneWidget);
  });
}
