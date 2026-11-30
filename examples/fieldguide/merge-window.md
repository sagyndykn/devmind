# Merge window

The Quartz merger holds late records in a 45-second grace window. After the window closes, an arriving record goes into the correction queue. Corrections preserve the original event timestamp and partition key.
