use `byu-ai-code-mother`;

-- 兼容已经有 app 表的数据库。已存在的历史记录保留。
create table if not exists chat_history
(
    id          bigint auto_increment primary key,
    message     mediumtext                         not null comment '消息',
    messageType varchar(32)                        not null comment 'user/ai/error',
    appId       bigint                             not null,
    userId      bigint                             not null,
    createTime  datetime default CURRENT_TIMESTAMP not null,
    updateTime  datetime default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP,
    isDelete    tinyint  default 0                 not null,
    index idx_appId_createTime (appId, createTime),
    index idx_createTime (createTime)
) comment '对话历史' collate = utf8mb4_unicode_ci;

-- 原表是 TEXT，流式生成的完整代码可能超过其容量。
alter table chat_history
    modify column message mediumtext not null comment '消息',
    modify column messageType varchar(32) not null comment 'user/ai/error';
