#!/bin/bash
source config.sh

echo "Creating DynamoDB tables..."
aws dynamodb create-table \
    --table-name CNV-Metrics-Fractals \
    --attribute-definitions AttributeName=bucketKey,AttributeType=S \
    --key-schema AttributeName=bucketKey,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-Metrics-GrayScott \
    --attribute-definitions AttributeName=bucketKey,AttributeType=S \
    --key-schema AttributeName=bucketKey,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-Metrics-DNA \
    --attribute-definitions AttributeName=bucketKey,AttributeType=S \
    --key-schema AttributeName=bucketKey,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-Fractals \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-GrayScott-NoStop \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-GrayScott-Stop \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-DNA \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

echo "Launching LB+AS instance..."
aws ec2 run-instances \
    --image-id resolve:ssm:/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64 \
    --instance-type t3.micro \
    --key-name $AWS_KEYPAIR_NAME \
    --security-group-ids $AWS_SECURITY_GROUP \
    --tag-specifications 'ResourceType=instance,Tags=[{Key=Name,Value=CNV-LoadBalancer}]' | \
    jq -r ".Instances[0].InstanceId" > lb-instance.id

echo "LB instance: $(cat lb-instance.id)"

aws ec2 wait instance-running --instance-ids $(cat lb-instance.id)

aws ec2 describe-instances \
    --instance-ids $(cat lb-instance.id) | \
    jq -r ".Reservations[0].Instances[0].NetworkInterfaces[0].PrivateIpAddresses[0].Association.PublicDnsName" > lb-instance.dns

echo "LB instance DNS: $(cat lb-instance.dns)"

# Aguardar SSH
while ! nc -z $(cat lb-instance.dns) 22; do
    echo "Waiting for SSH..."
    sleep 1
done

echo "Installing LB+AS on instance..."
scp -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH \
    ../loadbalancer/target/loadbalancer-1.0.0-SNAPSHOT-jar-with-dependencies.jar \
    ec2-user@$(cat lb-instance.dns):/home/ec2-user/

ssh -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH ec2-user@$(cat lb-instance.dns) << ENDSSH
sudo yum install java-11-amazon-corretto-devel.x86_64 -y

cat > /home/ec2-user/start-lb.sh << 'EOF'
#!/bin/bash
export AWS_ACCESS_KEY_ID=${AWS_ACCESS_KEY_ID}
export AWS_SECRET_ACCESS_KEY=${AWS_SECRET_ACCESS_KEY}
export AWS_DEFAULT_REGION=${AWS_DEFAULT_REGION}
export CNV_AMI_ID=$(cat /home/ec2-user/worker-image.id)
export CNV_KEY_NAME=${AWS_KEYPAIR_NAME}
export CNV_SEC_GROUP=${AWS_SECURITY_GROUP}
java -jar /home/ec2-user/loadbalancer-1.0.0-SNAPSHOT-jar-with-dependencies.jar >> /home/ec2-user/lb.log 2>&1
EOF

chmod +x /home/ec2-user/start-lb.sh

sudo bash -c 'cat > /etc/systemd/system/loadbalancer.service << EOF
[Unit]
Description=CNV Load Balancer + Auto Scaler
After=network.target

[Service]
Type=simple
User=ec2-user
ExecStart=/home/ec2-user/start-lb.sh
Restart=on-failure
RestartSec=5

[Install]
WantedBy=multi-user.target
EOF'

sudo systemctl daemon-reload
sudo systemctl enable loadbalancer
ENDSSH

# Copiar o ID da AMI worker para a instância do LB
scp -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH \
    image.id \
    ec2-user@$(cat lb-instance.dns):/home/ec2-user/worker-image.id

ssh -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH ec2-user@$(cat lb-instance.dns) \
    "sudo systemctl start loadbalancer"

echo "Deployment ready! LB address:"
echo "http://$(cat lb-instance.dns):8000"