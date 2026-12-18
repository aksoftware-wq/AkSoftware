========================================================================
AK SOFTWARE - MOBILE + DESKTOP FRIENDLY (JAVA + MYSQL + ANGULAR UI)
========================================================================
NEW UPDATES INCLUDED:
- Bill PDF aur Bill Image me ab Previous Balance (Opening Balance + us bill
  se pehle ke purane bills aur payments) automatically add hota hai.
- Same Wi-Fi (MySQL Live Sync), JSON Backup/Restore, aur Online Live Sync
  (Firebase Realtime Database) teeno options add kiye gaye hain.

1. MOBILE PAR CHALANE KE LIYE (Bina kisi server ke):
   - Seedha 'src/main/resources/static/index.html' file ko apne phone ke
     Chrome browser mein kholein.
   - Yeh automatically Mobile/Offline Mode mein chalega.

2. SAME WI-FI PAR LAPTOP + MOBILE LIVE SYNC (JAVA + MYSQL):
   - MySQL mein 'ak_software.sql' run karein.
   - 'src/main/resources/application.properties' mein apna MySQL password dalein.
   - 'server.address=0.0.0.0' already set hai.
   - 'AkPoultryApplication.java' run karein.
   - Laptop par kholein: http://localhost:8080
   - Laptop ke cmd mein 'ipconfig' se IPv4 address dekhein (jaise 192.168.1.10)
     aur same Wi-Fi par mobile Chrome mein kholein: http://192.168.1.10:8080

3. JSON BACKUP / RESTORE (WhatsApp / Offline Transfer):
   - Header mein 'Backup (JSON)' dabakar file save karein aur dusre device
     mein 'Restore (JSON)' se load karein.

4. ONLINE LIVE SYNC (Firebase Realtime Database):
   - Header mein 'Cloud Sync' button dabayein.
   - Apna Firebase Realtime Database URL dalein aur Save & Connect karein.
   - Push Local -> Cloud aur Pull Cloud -> Local se alag internet par bhi
     data sync karein.
