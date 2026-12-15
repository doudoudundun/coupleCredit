-- 044 (VPS): 食物 AI 识别支持 —— 与本地 044 等价，但回填按食物名匹配（VPS 库 id 不保证与本机一致）
-- 数据来源：中国食物成分表（第 6 版）/ USDA FDC 常用值

ALTER TABLE ingredient_nutrition
  ADD COLUMN calories_per_100g DECIMAL(8,2) NULL AFTER unit,
  ADD COLUMN protein_per_100g DECIMAL(8,2) NULL AFTER calories_per_100g,
  ADD COLUMN fat_per_100g DECIMAL(8,2) NULL AFTER protein_per_100g,
  ADD COLUMN carb_per_100g DECIMAL(8,2) NULL AFTER fat_per_100g,
  ADD COLUMN fiber_per_100g DECIMAL(8,2) NULL AFTER carb_per_100g,
  ADD COLUMN sugar_per_100g DECIMAL(8,2) NULL AFTER fiber_per_100g,
  ADD COLUMN sodium_mg_per_100g DECIMAL(8,2) NULL AFTER sugar_per_100g,
  ADD COLUMN grams_per_unit DECIMAL(8,2) NULL AFTER sodium_mg_per_100g,
  ADD COLUMN aliases VARCHAR(500) NULL AFTER grams_per_unit,
  ADD COLUMN source ENUM('seed','ai','manual') NOT NULL DEFAULT 'seed' AFTER aliases,
  ADD COLUMN verified TINYINT(1) NOT NULL DEFAULT 1 AFTER source;

ALTER TABLE meal_records
  ADD COLUMN items JSON NULL,
  ADD COLUMN protein_g DECIMAL(8,2) NULL,
  ADD COLUMN fat_g DECIMAL(8,2) NULL,
  ADD COLUMN carb_g DECIMAL(8,2) NULL,
  ADD COLUMN image_url VARCHAR(500) NULL;

UPDATE ingredient_nutrition SET calories_per_100g=144, protein_per_100g=13.3, fat_per_100g=8.8, carb_per_100g=2.8, sodium_mg_per_100g=131, grams_per_unit=50, aliases='鸡蛋,土鸡蛋,egg' WHERE name='鸡蛋';
UPDATE ingredient_nutrition SET calories_per_100g=199, protein_per_100g=14.0, fat_per_100g=15.6, carb_per_100g=1.8, grams_per_unit=60, aliases='煎蛋' WHERE name='煎鸡蛋';
UPDATE ingredient_nutrition SET calories_per_100g=160, protein_per_100g=12.0, fat_per_100g=11.0, carb_per_100g=3.0, grams_per_unit=70 WHERE name='炒鸡蛋';
UPDATE ingredient_nutrition SET calories_per_100g=144, protein_per_100g=13.3, fat_per_100g=8.8, carb_per_100g=2.8, sodium_mg_per_100g=131, grams_per_unit=50 WHERE name='煮鸡蛋';
UPDATE ingredient_nutrition SET calories_per_100g=60, protein_per_100g=11.6, fat_per_100g=0.1, carb_per_100g=3.1, grams_per_unit=33, aliases='蛋白' WHERE name='鸡蛋清';
UPDATE ingredient_nutrition SET calories_per_100g=190, protein_per_100g=12.7, fat_per_100g=12.7, carb_per_100g=6.3, sodium_mg_per_100g=2706, grams_per_unit=60 WHERE name='咸鸭蛋';
UPDATE ingredient_nutrition SET calories_per_100g=143, protein_per_100g=20.3, fat_per_100g=6.2, carb_per_100g=1.5, sodium_mg_per_100g=58, aliases='瘦肉' WHERE name='猪肉（瘦）';
UPDATE ingredient_nutrition SET calories_per_100g=395, protein_per_100g=13.2, fat_per_100g=37.0, carb_per_100g=2.4 WHERE name='猪肉（肥瘦）';
UPDATE ingredient_nutrition SET calories_per_100g=264, protein_per_100g=18.3, fat_per_100g=20.4, carb_per_100g=1.7 WHERE name='猪排骨';
UPDATE ingredient_nutrition SET calories_per_100g=129, protein_per_100g=19.3, fat_per_100g=3.5, carb_per_100g=5.0, sodium_mg_per_100g=68 WHERE name='猪肝';
UPDATE ingredient_nutrition SET calories_per_100g=106, protein_per_100g=20.2, fat_per_100g=2.3, carb_per_100g=1.2, sodium_mg_per_100g=53 WHERE name='牛肉（瘦）';
UPDATE ingredient_nutrition SET calories_per_100g=215, protein_per_100g=18.5, fat_per_100g=15.0, carb_per_100g=0.5 WHERE name='牛腩';
UPDATE ingredient_nutrition SET calories_per_100g=118, protein_per_100g=20.5, fat_per_100g=3.9, carb_per_100g=0.2, sodium_mg_per_100g=69 WHERE name='羊肉（瘦）';
UPDATE ingredient_nutrition SET calories_per_100g=133, protein_per_100g=19.4, fat_per_100g=5.0, carb_per_100g=2.5, sodium_mg_per_100g=65, aliases='鸡胸' WHERE name='鸡胸肉';
UPDATE ingredient_nutrition SET calories_per_100g=181, protein_per_100g=16.0, fat_per_100g=13.0, carb_per_100g=0.0 WHERE name='鸡腿肉';
UPDATE ingredient_nutrition SET calories_per_100g=194, protein_per_100g=17.0, fat_per_100g=11.8, carb_per_100g=4.6, grams_per_unit=60 WHERE name='鸡翅';
UPDATE ingredient_nutrition SET calories_per_100g=240, protein_per_100g=15.5, fat_per_100g=19.7, carb_per_100g=0.2 WHERE name='鸭肉';
UPDATE ingredient_nutrition SET calories_per_100g=113, protein_per_100g=16.6, fat_per_100g=5.2, carb_per_100g=0.0 WHERE name='草鱼';
UPDATE ingredient_nutrition SET calories_per_100g=108, protein_per_100g=17.1, fat_per_100g=2.7, carb_per_100g=3.8 WHERE name='鲫鱼';
UPDATE ingredient_nutrition SET calories_per_100g=109, protein_per_100g=17.6, fat_per_100g=4.1, carb_per_100g=0.5 WHERE name='鲤鱼';
UPDATE ingredient_nutrition SET calories_per_100g=127, protein_per_100g=17.7, fat_per_100g=4.9, carb_per_100g=3.1 WHERE name='带鱼';
UPDATE ingredient_nutrition SET calories_per_100g=87, protein_per_100g=16.4, fat_per_100g=2.4, carb_per_100g=2.0 WHERE name='虾仁';
UPDATE ingredient_nutrition SET calories_per_100g=101, protein_per_100g=18.2, fat_per_100g=1.4, carb_per_100g=1.2 WHERE name='基围虾';
UPDATE ingredient_nutrition SET calories_per_100g=139, protein_per_100g=17.2, fat_per_100g=7.8, carb_per_100g=0.0, aliases='鲑鱼,salmon' WHERE name='三文鱼';
UPDATE ingredient_nutrition SET calories_per_100g=62, protein_per_100g=10.1, fat_per_100g=1.1, carb_per_100g=2.8, aliases='花蛤,蚬子' WHERE name='蛤蜊';
UPDATE ingredient_nutrition SET calories_per_100g=346, protein_per_100g=7.4, fat_per_100g=0.8, carb_per_100g=77.9 WHERE name='大米';
UPDATE ingredient_nutrition SET calories_per_100g=116, protein_per_100g=2.6, fat_per_100g=0.3, carb_per_100g=25.9, grams_per_unit=200, aliases='米饭,大米饭,白饭' WHERE name='白米饭';
UPDATE ingredient_nutrition SET calories_per_100g=358, protein_per_100g=9.0, fat_per_100g=3.1, carb_per_100g=75.1 WHERE name='小米';
UPDATE ingredient_nutrition SET calories_per_100g=344, protein_per_100g=11.2, fat_per_100g=1.5, carb_per_100g=73.6, aliases='面粉,小麦粉' WHERE name='面粉';
UPDATE ingredient_nutrition SET calories_per_100g=348, protein_per_100g=11.2, fat_per_100g=1.5, carb_per_100g=74.5 WHERE name='面条（干）';
UPDATE ingredient_nutrition SET calories_per_100g=110, protein_per_100g=3.9, fat_per_100g=0.4, carb_per_100g=22.8 WHERE name='面条（煮）';
UPDATE ingredient_nutrition SET calories_per_100g=223, protein_per_100g=7.0, fat_per_100g=1.1, carb_per_100g=47.0, grams_per_unit=100, aliases='馍' WHERE name='馒头';
UPDATE ingredient_nutrition SET calories_per_100g=86, protein_per_100g=1.6, fat_per_100g=0.2, carb_per_100g=20.1, fiber_per_100g=2.2, aliases='地瓜,番薯,sweet potato' WHERE name='红薯';
UPDATE ingredient_nutrition SET calories_per_100g=76, protein_per_100g=2.0, fat_per_100g=0.2, carb_per_100g=17.2, fiber_per_100g=1.1, aliases='马铃薯,洋芋,potato' WHERE name='土豆';
UPDATE ingredient_nutrition SET calories_per_100g=82, protein_per_100g=8.1, fat_per_100g=3.7, carb_per_100g=4.2, aliases='嫩豆腐' WHERE name='豆腐';
UPDATE ingredient_nutrition SET calories_per_100g=140, protein_per_100g=16.2, fat_per_100g=3.6, carb_per_100g=11.5 WHERE name='豆腐干';
UPDATE ingredient_nutrition SET calories_per_100g=16, protein_per_100g=1.8, fat_per_100g=0.7, carb_per_100g=1.1, aliases='豆奶,soy milk' WHERE name='豆浆';
UPDATE ingredient_nutrition SET calories_per_100g=19, protein_per_100g=0.9, fat_per_100g=0.2, carb_per_100g=4.0, fiber_per_100g=0.5 WHERE name='西红柿';
UPDATE ingredient_nutrition SET calories_per_100g=16, protein_per_100g=0.8, fat_per_100g=0.2, carb_per_100g=2.9, aliases='青瓜' WHERE name='黄瓜';
UPDATE ingredient_nutrition SET calories_per_100g=13, protein_per_100g=1.3, fat_per_100g=0.3, carb_per_100g=2.0 WHERE name='生菜';
UPDATE ingredient_nutrition SET calories_per_100g=24, protein_per_100g=2.6, fat_per_100g=0.3, carb_per_100g=4.5 WHERE name='菠菜';
UPDATE ingredient_nutrition SET calories_per_100g=13, protein_per_100g=1.0, fat_per_100g=0.1, carb_per_100g=2.8, aliases='大白菜' WHERE name='白菜';
UPDATE ingredient_nutrition SET calories_per_100g=36, protein_per_100g=4.1, fat_per_100g=0.6, carb_per_100g=4.3, fiber_per_100g=1.6, aliases='绿花椰菜,西兰花' WHERE name='西兰花';
UPDATE ingredient_nutrition SET calories_per_100g=37, protein_per_100g=1.0, fat_per_100g=0.2, carb_per_100g=8.8, fiber_per_100g=1.1, aliases='红萝卜' WHERE name='胡萝卜';
UPDATE ingredient_nutrition SET calories_per_100g=21, protein_per_100g=0.9, fat_per_100g=0.1, carb_per_100g=5.0 WHERE name='白萝卜';
UPDATE ingredient_nutrition SET calories_per_100g=21, protein_per_100g=1.1, fat_per_100g=0.2, carb_per_100g=4.9 WHERE name='茄子';
UPDATE ingredient_nutrition SET calories_per_100g=22, protein_per_100g=1.4, fat_per_100g=0.3, carb_per_100g=3.7, aliases='甜椒,柿子椒' WHERE name='青椒';
UPDATE ingredient_nutrition SET calories_per_100g=39, protein_per_100g=1.1, fat_per_100g=0.2, carb_per_100g=9.0, aliases='葱头,洋葱' WHERE name='洋葱';
UPDATE ingredient_nutrition SET calories_per_100g=37, protein_per_100g=2.0, fat_per_100g=0.4, carb_per_100g=6.2 WHERE name='蒜苗';
UPDATE ingredient_nutrition SET calories_per_100g=26, protein_per_100g=2.4, fat_per_100g=0.4, carb_per_100g=3.2 WHERE name='韭菜';
UPDATE ingredient_nutrition SET calories_per_100g=14, protein_per_100g=0.8, fat_per_100g=0.1, carb_per_100g=2.5, aliases='西芹' WHERE name='芹菜';
UPDATE ingredient_nutrition SET calories_per_100g=18, protein_per_100g=2.1, fat_per_100g=0.1, carb_per_100g=2.9 WHERE name='豆芽';
UPDATE ingredient_nutrition SET calories_per_100g=884, protein_per_100g=0, fat_per_100g=100.0, carb_per_100g=0, grams_per_unit=0.92, aliases='油,植物油,菜油' WHERE name='食用油';
UPDATE ingredient_nutrition SET calories_per_100g=897, protein_per_100g=0, fat_per_100g=99.6, carb_per_100g=0 WHERE name='猪油';
UPDATE ingredient_nutrition SET calories_per_100g=63, protein_per_100g=5.6, fat_per_100g=0.1, carb_per_100g=10.1, sodium_mg_per_100g=5757, aliases='生抽,老抽' WHERE name='酱油';
UPDATE ingredient_nutrition SET calories_per_100g=30, protein_per_100g=2.1, fat_per_100g=0.3, carb_per_100g=4.9, sodium_mg_per_100g=262, aliases='陈醋,米醋' WHERE name='醋';
UPDATE ingredient_nutrition SET calories_per_100g=400, protein_per_100g=0, fat_per_100g=0, carb_per_100g=99.9, grams_per_unit=10, sugar_per_100g=99.9, aliases='砂糖,绵白糖' WHERE name='白糖';
UPDATE ingredient_nutrition SET calories_per_100g=0, protein_per_100g=0, fat_per_100g=0, carb_per_100g=0, sodium_mg_per_100g=38758, aliases='食盐,精盐' WHERE name='盐';
UPDATE ingredient_nutrition SET calories_per_100g=19, protein_per_100g=0.9, fat_per_100g=0.2, carb_per_100g=4.0, grams_per_unit=150, aliases='西红柿,tomato' WHERE name='番茄';
UPDATE ingredient_nutrition SET calories_per_100g=12, protein_per_100g=0.4, fat_per_100g=0.2, carb_per_100g=2.6, grams_per_unit=300 WHERE name='冬瓜';
UPDATE ingredient_nutrition SET calories_per_100g=72, protein_per_100g=2.8, fat_per_100g=2.7, carb_per_100g=10.0, grams_per_unit=200, aliases='yogurt' WHERE name='酸奶';
UPDATE ingredient_nutrition SET calories_per_100g=346, protein_per_100g=0.2, fat_per_100g=0.1, carb_per_100g=85.0, grams_per_unit=9, aliases='生粉' WHERE name='淀粉';
UPDATE ingredient_nutrition SET calories_per_100g=264, protein_per_100g=18.3, fat_per_100g=20.4, carb_per_100g=1.7, grams_per_unit=60, aliases='猪排骨,肋排' WHERE name='排骨';
UPDATE ingredient_nutrition SET calories_per_100g=346, protein_per_100g=1.2, fat_per_100g=0.1, carb_per_100g=85.0 WHERE name='玉米淀粉';
UPDATE ingredient_nutrition SET calories_per_100g=54, protein_per_100g=3.0, fat_per_100g=3.2, carb_per_100g=3.4, aliases='纯牛奶,milk' WHERE name='牛奶';
UPDATE ingredient_nutrition SET calories_per_100g=342, protein_per_100g=5.9, fat_per_100g=34.4, carb_per_100g=5.5, aliases='cream cheese,芝士' WHERE name='奶油奶酪';
UPDATE ingredient_nutrition SET calories_per_100g=144, protein_per_100g=13.3, fat_per_100g=8.8, carb_per_100g=2.8, grams_per_unit=50 WHERE name='鸡蛋（个）';
UPDATE ingredient_nutrition SET calories_per_100g=884, protein_per_100g=0, fat_per_100g=100.0, carb_per_100g=0, grams_per_unit=0.92 WHERE name='油';
UPDATE ingredient_nutrition SET calories_per_100g=400, protein_per_100g=0, fat_per_100g=0, carb_per_100g=99.9, grams_per_unit=10, sugar_per_100g=99.9, aliases='白糖,砂糖' WHERE name='糖';
UPDATE ingredient_nutrition SET calories_per_100g=106, protein_per_100g=20.2, fat_per_100g=2.3, carb_per_100g=1.2, aliases='牛肉' WHERE name='牛肉';
UPDATE ingredient_nutrition SET calories_per_100g=31, protein_per_100g=2.1, fat_per_100g=0.5, carb_per_100g=3.7, aliases='芫荽,香菜' WHERE name='香菜';
UPDATE ingredient_nutrition SET calories_per_100g=29, protein_per_100g=1.9, fat_per_100g=0.4, carb_per_100g=5.0, grams_per_unit=5, aliases='辣椒,小米椒' WHERE name='小米辣';
UPDATE ingredient_nutrition SET calories_per_100g=395, protein_per_100g=13.2, fat_per_100g=37.0, carb_per_100g=2.4, aliases='肉糜,猪肉末' WHERE name='肉末';
UPDATE ingredient_nutrition SET calories_per_100g=346, protein_per_100g=7.4, fat_per_100g=0.8, carb_per_100g=77.9, grams_per_unit=208, aliases='大米,稻米' WHERE name='白米';
UPDATE ingredient_nutrition SET calories_per_100g=364, protein_per_100g=7.5, fat_per_100g=2.7, carb_per_100g=76.2, grams_per_unit=187, aliases='brown rice' WHERE name='糙米';
UPDATE ingredient_nutrition SET calories_per_100g=15, protein_per_100g=1.4, fat_per_100g=0.2, carb_per_100g=2.3, aliases='小白菜,油菜' WHERE name='青菜';
UPDATE ingredient_nutrition SET calories_per_100g=80, protein_per_100g=2.5, fat_per_100g=0.3, carb_per_100g=17.0 WHERE name='葱姜蒜';
UPDATE ingredient_nutrition SET calories_per_100g=15, protein_per_100g=1.1, fat_per_100g=0.2, carb_per_100g=2.4, sodium_mg_per_100g=1500, grams_per_unit=300 WHERE name='酸菜';
UPDATE ingredient_nutrition SET calories_per_100g=322, protein_per_100g=15.2, fat_per_100g=30.5, carb_per_100g=2.4, sodium_mg_per_100g=1600, grams_per_unit=17 WHERE name='咸蛋黄';
UPDATE ingredient_nutrition SET calories_per_100g=150, protein_per_100g=1.5, fat_per_100g=0.2, carb_per_100g=36.0, aliases='醪糟,酒酿' WHERE name='甜白酒';
UPDATE ingredient_nutrition SET calories_per_100g=250, protein_per_100g=0.4, fat_per_100g=0.1, carb_per_100g=62.0, sugar_per_100g=60.0, aliases='玫瑰酱' WHERE name='玫瑰花酱';
UPDATE ingredient_nutrition SET calories_per_100g=82, protein_per_100g=2.5, fat_per_100g=3.0, carb_per_100g=11.5, grams_per_unit=245, aliases='旺仔,复原乳' WHERE name='旺仔牛奶';
UPDATE ingredient_nutrition SET calories_per_100g=346, protein_per_100g=0.2, fat_per_100g=0.1, carb_per_100g=85.0, grams_per_unit=1.5 WHERE name='淀粉点';
