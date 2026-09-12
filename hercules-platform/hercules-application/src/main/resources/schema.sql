-- Hercules schema（学期模型版，2026-09 重构）
-- 兼容 MySQL 8 与 H2 (MODE=MySQL)。
-- 设计说明见《开发文档/数据库设计.md》：课程目录（t_course）与开课班次（t_course_offering）分离，
-- 可选的单元是班次；不建外键约束（应用层守卫 + 唯一键兜底，与既有风格一致），
-- 唯一键同时充当查询索引（前缀列覆盖 semester_id / student_id / student_no 等查询路径）。
-- JSON 列统一用 TEXT 承载（应用层经 Jackson 校验）。

-- ===== 维表与主档 =====

-- 院系
CREATE TABLE IF NOT EXISTS t_department (
    id        BIGINT PRIMARY KEY AUTO_INCREMENT,
    dept_code VARCHAR(32) NOT NULL,
    dept_name VARCHAR(64) NOT NULL,
    CONSTRAINT uk_department_code UNIQUE (dept_code)
);

-- 专业（挂院系）
CREATE TABLE IF NOT EXISTS t_major (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    major_code         VARCHAR(32) NOT NULL,
    major_name         VARCHAR(64) NOT NULL,
    department_id      BIGINT,
    credit_requirement INT,                -- 毕业学分要求（信息性）
    CONSTRAINT uk_major_code UNIQUE (major_code)
);

-- 学期（8 个；选课窗口 [enroll_start, enroll_end] 是「当前学期」判定依据）
CREATE TABLE IF NOT EXISTS t_semester (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    semester_code VARCHAR(32) NOT NULL,    -- 如 2026-2027-1
    semester_name VARCHAR(64),
    year_label    VARCHAR(16),             -- 如 2026-2027
    term_no       TINYINT,                 -- 1 秋季 2 春季
    start_date    DATE,
    end_date      DATE,
    enroll_start  DATETIME,                -- 选课窗口开始
    enroll_end    DATETIME,                -- 选课窗口结束（系统时间落在窗口内 → 当前学期）
    CONSTRAINT uk_semester_code UNIQUE (semester_code)
);

-- 教师
CREATE TABLE IF NOT EXISTS t_teacher (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    teacher_no    VARCHAR(32) NOT NULL,
    name          VARCHAR(32) NOT NULL,
    gender        TINYINT,                 -- 1 男 2 女
    title         VARCHAR(16),             -- 教授/副教授/讲师/助教
    department_id BIGINT,
    phone         VARCHAR(20),
    email         VARCHAR(64),
    CONSTRAINT uk_teacher_no UNIQUE (teacher_no)
);

-- 学生（2000 人级测试库；t_user.student_id 存业务学号 = 本表 student_no）
CREATE TABLE IF NOT EXISTS t_student (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    student_no  BIGINT      NOT NULL,      -- 学号：入学年 + 4 位序号
    name        VARCHAR(32) NOT NULL,
    gender      TINYINT,                   -- 1 男 2 女
    major_id    BIGINT,
    grade       VARCHAR(16),               -- 入学学年，如 2026
    class_name  VARCHAR(32),               -- 行政班，如 计科2601
    enroll_year VARCHAR(16),
    status      TINYINT     NOT NULL DEFAULT 1, -- 1 在读 0 离校
    CONSTRAINT uk_student_no UNIQUE (student_no)
);

-- ===== 课程目录（主档，150 门级；id 跨学期稳定，先修课引用本表 id）=====

CREATE TABLE IF NOT EXISTS t_course (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    course_code        VARCHAR(32)  NOT NULL,
    course_name        VARCHAR(128) NOT NULL,
    credit             DECIMAL(2,1) NOT NULL,          -- 1~4 学分（如 2.5）
    category           VARCHAR(32),                    -- 公共基础/专业基础/专业核心/通识选修/实践
    department_id      BIGINT,                         -- 开课院系
    prerequisites_json TEXT,                           -- 先修课程【目录】id 数组 JSON，如 [1,2]
    syllabus_url       VARCHAR(256),                   -- 大纲文件 URL（占位）
    syllabus_text      TEXT,                           -- 大纲正文（RAG 数据源，300~500 字）
    status             TINYINT      NOT NULL DEFAULT 1, -- 1 启用 0 停用
    update_time        DATETIME(3)  NOT NULL,
    CONSTRAINT uk_course_code UNIQUE (course_code)
);

-- ===== 开课班次（可选的单元：某学期某门课的一个班次）=====

CREATE TABLE IF NOT EXISTS t_course_offering (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    course_id    BIGINT      NOT NULL,      -- 目录课程 id（t_course.id）
    semester_id  BIGINT      NOT NULL,      -- 学期 id（t_semester.id）
    teacher_id   BIGINT,                    -- 任课教师 id（t_teacher.id）
    section_no   INT         NOT NULL DEFAULT 1, -- 班次序号（热门课第 2 班次 = 2）
    capacity     INT         NOT NULL,      -- 容量 60~200（测试库均值 120）
    enrolled     INT         NOT NULL DEFAULT 0, -- 已选人数 [0, capacity]
    schedule_json TEXT,                     -- 上课时间 {"day":1,"sections":[1,2]}
    location     VARCHAR(64),               -- 上课地点
    status       TINYINT     NOT NULL DEFAULT 1, -- 1 开放 0 关闭
    update_time  DATETIME(3) NOT NULL,
    CONSTRAINT uk_sem_course_section UNIQUE (semester_id, course_id, section_no)
);

-- ===== 选课记录（改：指向开课班次）=====

CREATE TABLE IF NOT EXISTS t_enrollment (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    student_id  BIGINT      NOT NULL,       -- 学生业务号（t_student.student_no）
    offering_id BIGINT      NOT NULL,       -- 开课班次 id（t_course_offering.id）
    status      TINYINT     NOT NULL,       -- 0-预选 1-已选 2-退选
    create_time DATETIME(3) NOT NULL,
    update_time DATETIME(3) NOT NULL,
    -- 每对学生-班次至多一行，状态原地流转（选→退→再选为 UPDATE 回 status=1，不新增行）；
    -- 重复选课由应用层守卫拦截（EnrollmentService.enroll），本约束作为并发双击的数据库兜底
    CONSTRAINT uk_student_offering UNIQUE (student_id, offering_id)
);

-- ===== 以下为既有表（结构不变）=====

CREATE TABLE IF NOT EXISTS t_cache_version (
    id                BIGINT PRIMARY KEY AUTO_INCREMENT,
    cache_key         VARCHAR(255) NOT NULL,
    node_id           VARCHAR(50)  NOT NULL,
    current_version   BIGINT       NOT NULL,
    vector_clock_json TEXT,
    update_time       DATETIME(3)  NOT NULL,
    CONSTRAINT uk_cache_key UNIQUE (cache_key)
);

-- 巡检修复日志（巡检引擎 Sprint 使用，MVP 不写入）
CREATE TABLE IF NOT EXISTS t_repair_log (
    id             BIGINT PRIMARY KEY AUTO_INCREMENT,
    cache_key      VARCHAR(255) NOT NULL,
    mysql_value    TEXT,
    redis_value    TEXT,
    conflict_type  TINYINT,                     -- 1-版本冲突 2-数据丢失 3-数据不一致
    repair_status  TINYINT DEFAULT 0,           -- 0-待修复 1-自动修复成功 2-人工介入
    compensate_sql TEXT,
    retry_count    INT DEFAULT 0,
    create_time    DATETIME(3) NOT NULL,
    repair_time    DATETIME(3)
);

-- 智能体调用链记录
CREATE TABLE IF NOT EXISTS t_agent_trace (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    trace_id        VARCHAR(64) NOT NULL,
    session_id      VARCHAR(64) NOT NULL,
    agent_name      VARCHAR(64) NOT NULL,
    input_prompt    TEXT,
    output_content  TEXT,
    llm_model       VARCHAR(32),
    llm_latency_ms  INT,
    status          TINYINT,
    create_time     DATETIME(3) NOT NULL
);

-- 认证用户表（种子账号由 AuthUserSeeder / TestDataSeeder 幂等写入，BCrypt 密文启动时生成）
CREATE TABLE IF NOT EXISTS t_user (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    username    VARCHAR(50)  NOT NULL,
    password    VARCHAR(60)  NOT NULL,          -- BCrypt（强度 10）
    role        VARCHAR(20)  NOT NULL,          -- STUDENT / ADMIN
    student_id  BIGINT,                         -- 学生业务号（选课用，= t_student.student_no）；管理员为 NULL
    status      TINYINT      NOT NULL DEFAULT 1,-- 1 启用 0 停用
    create_time DATETIME(3)  NOT NULL,
    CONSTRAINT uk_user_username UNIQUE (username)
);
