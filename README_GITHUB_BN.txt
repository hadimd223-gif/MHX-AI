GitHub-এ বিল্ড করার নিয়ম
1. জিপ আনজিপ করুন। mhx-app ফোল্ডারের ভেতরের জিনিসগুলো রিপোর একদম উপরে (root) থাকবে।
2. রিপোটি অবশ্যই Private রাখুন (সাইনিং কী আর পাসওয়ার্ড ভেতরে আছে)।
3. GitHub Desktop দিয়ে আপলোড করুন, যাতে .github ফোল্ডার বাদ না যায়।
4. Actions ট্যাবে বিল্ড শেষ হলে নিচের Artifacts থেকে APK নামান।

MHX PANEL-এর লাইসেন্স চালু করতে
1. Firebase প্রজেক্ট খুলুন, Android অ্যাপ যোগ করুন: com.mhx.panel
2. Authentication-এ Anonymous (অ্যাপের জন্য) ও Email/Password (অ্যাডমিনের জন্য) চালু করুন।
3. google-services.json-এর পুরো লেখা GitHub > Settings > Secrets and variables > Actions-এ
   GOOGLE_SERVICES_JSON নামে সেভ করুন, তারপর আবার বিল্ড দিন।
4. বাকি সার্ভার ডিপ্লয়: panel/README.md (Functions-এর জন্য Blaze প্ল্যান লাগে)।
