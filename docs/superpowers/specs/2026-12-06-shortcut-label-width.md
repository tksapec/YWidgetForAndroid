# Launcher shortcut label width

## Goal

Make the three app shortcuts in the widget footer easier to identify while keeping the widget's existing dimensions and single-line layout.

## Design

The footer currently truncates labels at two grapheme clusters when all three app slots are populated. Use the actual Glance widget width to adapt the limit. At widths of at least 360dp, allow five clusters for three populated shortcuts, six for two, and seven for one; keep five for zero. Below 360dp, retain conservative limits of three for three shortcuts, four for two, and five for one or zero. The existing footer status and date remain in place and retain their current layout behavior. Do not change slot count, settings, package targets, widget dimensions, or shortcut actions.

## Acceptance

- Wide widgets show more of the selected app names; narrow widgets retain a conservative limit.
- The width threshold is 360dp and the narrow-width limits remain 3/4/5/5.
- Existing grapheme-safe truncation behavior remains intact.
- Android widget layout, settings, and placement remain compatible.
